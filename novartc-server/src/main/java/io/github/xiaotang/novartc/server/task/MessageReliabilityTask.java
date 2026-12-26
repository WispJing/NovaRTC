package io.github.xiaotang.novartc.server.task;

import com.mongodb.client.model.CountOptions;
import com.mongodb.client.model.IndexOptions;
import io.github.xiaotang.novartc.common.job.JobHandler;
import io.github.xiaotang.novartc.server.entity.mongodb.DispatchStatus;
import io.github.xiaotang.novartc.server.monitor.ReliabilityAlerts;
import io.github.xiaotang.novartc.server.monitor.ReliabilityMetrics;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.redisson.api.RedissonClient;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static io.github.xiaotang.novartc.server.entity.mongodb.DispatchFields.NEXT_RETRY_AT;
import static io.github.xiaotang.novartc.server.entity.mongodb.DispatchFields.STATUS;
import static io.github.xiaotang.novartc.server.entity.mongodb.MessageFields.COLLECTION;
import static io.github.xiaotang.novartc.server.entity.mongodb.MessageFields.SERVER_TIME;

/**
 * 只读巡检，不抢占、不重放任务。整个采集和告警状态迁移由同一把看门狗锁串行保护。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MessageReliabilityTask {
    private final MongoTemplate mongo;
    private final RedissonClient redisson;
    private final ReliabilityMetrics metrics;
    private final ReliabilityAlerts alerts;
    private boolean indexed;

    @JobHandler(jobName = "消息可靠性巡检", remark = "统计分发和客户端可靠性指标，通知异常与恢复")
    public void execute() {
        var lock = redisson.getLock(ReliabilityMetrics.PREFIX + "inspection");
        if (!lock.tryLock()) return;
        try {
            Map<String, Double> values = new LinkedHashMap<>();
            inspectDispatch(values);
            Instant now = Instant.now();
            Map<String, Long> counts = metrics.window(now);
            long retry = counts.getOrDefault("retry", 0L);
            long confirmed = counts.getOrDefault("confirmed", 0L);
            long unknown = counts.getOrDefault("unknown", 0L);
            long failed = counts.getOrDefault("syncFailed", 0L);
            Map<String, Long> samples = Map.of("retryRate", retry + counts.getOrDefault("first", 0L),
                    "ackMillis", confirmed, "unknownRate", unknown + confirmed,
                    "syncFailureRate", failed + counts.getOrDefault("syncOk", 0L));
            values.put("retryRate", average(retry, samples.get("retryRate")));
            values.put("ackMillis", average(counts.getOrDefault("ackMillis", 0L), confirmed));
            values.put("unknownRate", average(unknown, samples.get("unknownRate")));
            values.put("syncFailureRate", average(failed, samples.get("syncFailureRate")));
            if (!lock.isHeldByCurrentThread()) throw new IllegalStateException("巡检锁已失效");
            metrics.publish(values, now);
            log.info("消息可靠性巡检: at={}, values={}, samples={}", now, values, samples);
            alerts.evaluate(values, samples, now);
        } finally {
            if (lock.isHeldByCurrentThread()) lock.unlock();
        }
    }

    private double average(long sum, long count) {
        return count == 0 ? Double.NaN : (double) sum / count;
    }

    private void inspectDispatch(Map<String, Double> values) {
        var messages = mongo.getCollection(COLLECTION);
        // 待处理、处理中、重试均保留下次领取时间；交接完成、死信和撤回均移除。
        Document pending = new Document(NEXT_RETRY_AT, new Document("$exists", true));
        Document dead = new Document(STATUS, DispatchStatus.DEAD.name());
        String activeIndex = "idx_dispatch_active_time";
        String deadIndex = "idx_dispatch_dead";
        if (!indexed) {
            // 首次巡检建部分索引，避免在实时分发启动时等待历史数据扫描。
            messages.createIndex(new Document(SERVER_TIME, 1).append(NEXT_RETRY_AT, 1),
                    new IndexOptions().name(activeIndex).partialFilterExpression(pending));
            messages.createIndex(new Document(STATUS, 1),
                    new IndexOptions().name(deadIndex).partialFilterExpression(dead));
            indexed = true;
        }
        long backlog = messages.countDocuments(pending, new CountOptions().hintString(activeIndex).maxTime(5, TimeUnit.SECONDS));
        long deadCount = messages.countDocuments(dead, new CountOptions().hintString(deadIndex).maxTime(5, TimeUnit.SECONDS));
        Document oldest = messages.find(pending).hintString(activeIndex).sort(new Document(SERVER_TIME, 1))
                .projection(new Document(SERVER_TIME, 1).append("_id", 0)).maxTime(5, TimeUnit.SECONDS).first();
        long age = oldest == null ? 0 : Duration.between(oldest.getDate(SERVER_TIME).toInstant(), Instant.now()).toSeconds();
        values.put("backlog", (double) backlog);
        values.put("oldestSeconds", (double) Math.max(0, age));
        values.put("dead", (double) deadCount);
    }
}
