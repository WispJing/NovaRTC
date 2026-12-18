package io.github.xiaotang.novartc.server.monitor;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 只在巡检锁内调用。活动集合和待通知批次原子替换，失败保留原事件 ID。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReliabilityAlerts {
    private static final String STATE = ReliabilityMetrics.PREFIX + "alerts";
    private static final ObjectMapper JSON = new ObjectMapper();
    private final StringRedisTemplate redis;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    @Value("${im.reliability.webhook:}")
    private String webhook;
    @Value("${im.reliability.min-samples:20}")
    private int minSamples;
    @Value("${im.reliability.backlog:100}")
    private long backlog;
    @Value("${im.reliability.oldest-seconds:120}")
    private long oldestSeconds;
    @Value("${im.reliability.dead:1}")
    private long dead;
    @Value("${im.reliability.retry-rate:0.1}")
    private double retryRate;
    @Value("${im.reliability.ack-millis:5000}")
    private long ackMillis;
    @Value("${im.reliability.unknown-rate:0.05}")
    private double unknownRate;
    @Value("${im.reliability.sync-failure-rate:0.1}")
    private double syncFailureRate;

    private record Change(String metric, String status, double value, double threshold, Long samples) {}
    private record Event(String eventId, String at, List<Change> changes) {}
    private record State(Set<String> active, List<Event> pending) {}

    public void evaluate(Map<String, Double> values, Map<String, Long> samples, Instant now) {
        Map<String, Number> thresholds = Map.of("backlog", backlog, "oldestSeconds", oldestSeconds, "dead", dead,
                "retryRate", retryRate, "ackMillis", ackMillis, "unknownRate", unknownRate, "syncFailureRate", syncFailureRate);
        if (minSamples < 1 || thresholds.values().stream().anyMatch(n -> !Double.isFinite(n.doubleValue()) || n.doubleValue() <= 0)
                || retryRate > 1 || unknownRate > 1 || syncFailureRate > 1) {
            throw new IllegalStateException("im.reliability 阈值必须为正，比例不得超过 1");
        }
        try {
            String saved = redis.opsForValue().get(STATE);
            State state = saved == null ? new State(Set.of(), List.of()) : JSON.readValue(saved, State.class);
            List<Event> pending = new ArrayList<>(state.pending());
            Set<String> active = new HashSet<>(state.active());
            List<Change> changes = new ArrayList<>();
            values.forEach((key, value) -> {
                Long count = samples.get(key);
                // 无样本或样本不足时维持原状态，不能把断流误判为恢复。
                if (!Double.isFinite(value) || (count != null && count < minSamples)) return;
                double threshold = thresholds.get(key).doubleValue();
                boolean firing = value >= threshold;
                if (firing ? active.add(key) : active.remove(key)) {
                    changes.add(new Change(key, firing ? "FIRING" : "RESOLVED", value, threshold, count));
                }
            });
            if (!changes.isEmpty()) {
                Event event = new Event(UUID.randomUUID().toString(), now.toString(), changes);
                log.warn("消息可靠性状态变化: {}", JSON.writeValueAsString(event));
                if (!webhook.isBlank()) {
                    if (pending.size() >= 128) {
                        log.error("消息可靠性通知队列已满，淘汰最早批次: {}", pending.removeFirst().eventId());
                    }
                    pending.add(event);
                }
                save(active, pending);
            }
            // 通知故障不阻塞下一轮判定。按顺序补发，避免恢复先于告警，每次限制总耗时。
            for (int i = 0; i < 3 && !pending.isEmpty() && !webhook.isBlank(); i++) {
                deliver(pending.getFirst());
                pending.removeFirst();
                save(active, pending);
            }
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("消息可靠性告警状态序列化失败");
        }
    }

    private void save(Set<String> active, List<Event> pending) throws JsonProcessingException {
        redis.opsForValue().set(STATE, JSON.writeValueAsString(new State(active, pending)));
    }

    private void deliver(Event event) throws JsonProcessingException {
        String body = JSON.writeValueAsString(event);
        try {
            URI target = URI.create(webhook);
            if (!"https".equalsIgnoreCase(target.getScheme()) || target.getUserInfo() != null) {
                throw new IllegalArgumentException();
            }
            HttpRequest request = HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json").header("Idempotency-Key", event.eventId())
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status / 100 != 2) throw new IOException();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("消息可靠性通知中断，等待下轮重试");
        } catch (IOException | RuntimeException failure) {
            // URL 可能含密钥，不能让 HTTP 异常原文进入日志或任务结果。
            throw new IllegalStateException("消息可靠性 Webhook 失败，等待下轮重试: " + event.eventId());
        }
    }
}
