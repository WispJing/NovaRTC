package io.github.xiaotang.novartc.server.monitor;

import io.github.xiaotang.novartc.server.config.UserContextHolder;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 分发路径只做内存计数。所有节点共享 UTC 分钟桶及最近一次巡检快照。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReliabilityMetrics {
    public static final String PREFIX = "im:{reliability}:";
    private static final String SNAPSHOT = PREFIX + "snapshot";
    private static final DefaultRedisScript<Long> ADD = new DefaultRedisScript<>("""
            if #KEYS == 2 then
                local n = redis.call('incr', KEYS[2])
                if n == 1 then redis.call('expire', KEYS[2], 120) end
                if n > 30 then return 0 end
            end
            for i = 1, #ARGV, 2 do
                redis.call('hincrby', KEYS[1], ARGV[i], ARGV[i+1])
            end
            redis.call('expire', KEYS[1], 600)
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final MeterRegistry registry;
    private final AtomicLong first = new AtomicLong();
    private final AtomicLong retries = new AtomicLong();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("im-reliability-metrics").factory());
    private volatile Map<String, String> snapshot = Map.of();

    public record Report(int confirmed, int unknown, int ackMillis, int syncOk, int syncFailed) {
        boolean valid() {
            return confirmed >= 0 && unknown >= 0 && confirmed + (long) unknown <= 200
                    && ackMillis >= 0 && ackMillis <= 60000L * confirmed
                    && syncOk >= 0 && syncFailed >= 0 && syncOk + (long) syncFailed <= 200
                    && confirmed + unknown + syncOk + syncFailed > 0;
        }
    }

    @PostConstruct
    void start() {
        for (String key : List.of("backlog", "oldestSeconds", "dead", "retryRate", "ackMillis",
                "unknownRate", "syncFailureRate", "timestamp")) {
            Gauge.builder("im.reliability." + key, this, metrics -> metrics.value(key)).register(registry);
        }
        worker.scheduleWithFixedDelay(this::refresh, 0, 5, TimeUnit.SECONDS);
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }

    public void dispatchAttempt(boolean retry) {
        (retry ? retries : first).incrementAndGet();
    }

    public boolean report(Report report) {
        String user = UserContextHolder.getUserId();
        if (user == null || !report.valid()) return false;
        long minute = Instant.now().getEpochSecond() / 60;
        return Long.valueOf(1).equals(redis.execute(ADD, List.of(bucket(minute), PREFIX + "quota:" + minute + ":" + user),
                "confirmed", Integer.toString(report.confirmed()), "unknown", Integer.toString(report.unknown()),
                "ackMillis", Integer.toString(report.ackMillis()), "syncOk", Integer.toString(report.syncOk()),
                "syncFailed", Integer.toString(report.syncFailed())));
    }

    private String bucket(long minute) {
        return PREFIX + "minute:" + minute;
    }

    private void refresh() {
        try {
            long initial = first.getAndSet(0);
            long retry = retries.getAndSet(0);
            if (initial + retry > 0) {
                redis.execute(ADD, List.of(bucket(Instant.now().getEpochSecond() / 60)),
                        "first", Long.toString(initial), "retry", Long.toString(retry));
            }
            snapshot = redis.<String, String>opsForHash().entries(SNAPSHOT);
        } catch (RuntimeException failure) {
            // 不确定写入结果时不重复累计，也不能让采集线程退出。
            log.warn("可靠性指标刷新失败: {}", failure.getClass().getSimpleName());
        }
    }

    /**
     * 只统计已经结束的五个分钟桶，不因本轮执行时间偏移改变分母。
     */
    public Map<String, Long> window(Instant now) {
        Map<String, Long> counts = new HashMap<>();
        for (int i = 1; i <= 5; i++) {
            redis.<String, String>opsForHash().entries(bucket(now.getEpochSecond() / 60 - i))
                    .forEach((key, value) -> counts.merge(key, Long.parseLong(value), Long::sum));
        }
        return counts;
    }

    public void publish(Map<String, Double> values, Instant now) {
        Map<String, String> data = new HashMap<>();
        values.forEach((key, value) -> data.put(key, value.toString()));
        data.put("timestamp", Long.toString(now.getEpochSecond()));
        redis.<String, String>opsForHash().putAll(SNAPSHOT, data);
        snapshot = data;
    }

    private double value(String key) {
        Map<String, String> data = snapshot;
        long timestamp = Long.parseLong(data.getOrDefault("timestamp", "0"));
        if (key.equals("timestamp")) return timestamp;
        if (Instant.now().getEpochSecond() - timestamp > 180) return Double.NaN;
        return Double.parseDouble(data.getOrDefault(key, "NaN"));
    }
}
