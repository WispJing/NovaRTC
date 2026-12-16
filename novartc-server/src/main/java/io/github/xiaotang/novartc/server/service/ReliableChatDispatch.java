package io.github.xiaotang.novartc.server.service;

import io.github.xiaotang.novartc.server.entity.mongodb.IMMessage;
import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.github.xiaotang.novartc.server.queue.ChatDispatchService;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/** MongoDB 单文档发件箱。交接允许重复，不能用交接结果推断客户端已收到。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReliableChatDispatch {
    private static final String STATUS = "dispatch.status";
    private static final String DUE = "dispatch.nextRetryAt";
    private static final String OWNER = "dispatch.leaseOwner";
    private static final String VERSION = "dispatch.leaseVersion";
    private static final String UNTIL = "dispatch.leaseUntil";
    private static final String ERROR = "dispatch.lastError";
    private static final String ATTEMPTS = "dispatch.attempts";
    private final MongoTemplate mongo;
    private final ChatDispatchService transport;
    private final DispatchMessageAssembler assembler;
    private final String owner = UUID.randomUUID().toString();
    private final ScheduledExecutorService scanner = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("im-dispatch-recovery").factory());
    private final ExecutorService workers = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("im-dispatch-worker-", 0).factory());
    private Semaphore slots;

    @Value("${im.dispatch.retry-seconds:1,3,10,30,60,300,900}")
    private int[] retrySeconds;
    @Value("${im.dispatch.lease-seconds:60}")
    private int leaseSeconds;
    @Value("${im.dispatch.scan-millis:1000}")
    private int scanMillis;
    @Value("${im.dispatch.batch-size:64}")
    private int batchSize;
    @Value("${im.dispatch.recovery-concurrency:4}")
    private int concurrency;

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (scanMillis <= 0 || leaseSeconds <= 0 || batchSize <= 0 || concurrency <= 0 || retrySeconds.length == 0
                || Arrays.stream(retrySeconds).anyMatch(delay -> delay <= 0)) {
            throw new IllegalArgumentException("im.dispatch 调度参数必须为正数");
        }
        // 即使关闭了 Spring 自动索引，按 ID 交接和后台到期扫描也不能退化为全表扫描。
        var indexes = mongo.indexOps(IMMessage.class);
        indexes.ensureIndex(new Index().on("message_id", Sort.Direction.ASC).unique().named("idx_message_id"));
        indexes.ensureIndex(new Index().on(DUE, Sort.Direction.ASC)
                .partial(PartialIndexFilter.of(Criteria.where(DUE).exists(true))).named("idx_dispatch_due"));
        slots = new Semaphore(concurrency);
        scanner.scheduleWithFixedDelay(this::recover, 0, scanMillis, TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    public void stop() {
        scanner.shutdownNow();
        workers.shutdown();
    }

    /** 已向发送方确认入库，后续异常不能再发送“保存失败”的系统消息。 */
    public void dispatchNow(ChatMessage.MsgBody persisted) {
        String messageId = persisted.getMessageId();
        try {
            Query pending = Query.query(Criteria.where("message_id").is(messageId).and(STATUS).is("PENDING"));
            // 即时路径复用已规范化的回显帧，不回读正文或再次反序列化附件。
            pending.fields().include("message_id", "dispatch");
            IMMessage row = claim(pending);
            if (row != null) dispatch(row, persisted);
        } catch (RuntimeException failure) {
            log.warn("即时分发中断，等待扫描恢复: messageId={}, error={}", messageId, failure.getClass().getSimpleName());
        }
    }

    private void recover() {
        try {
            for (int i = 0; i < batchSize && !scanner.isShutdown(); i++) {
                // 先取得执行容量再领取租约，不让任务在内存队列中等待到过期。
                slots.acquire();
                boolean submitted = false;
                try {
                    Criteria due = Criteria.where(DUE).lte(Instant.now()).and(STATUS).in("PENDING", "RETRY", "PROCESSING");
                    IMMessage row = claim(Query.query(due).with(Sort.by(DUE)));
                    if (row == null) break;
                    workers.execute(() -> recoverOne(row));
                    submitted = true;
                } finally {
                    if (!submitted) slots.release();
                }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException failure) {
            log.error("分发补偿扫描中断，下一轮继续: error={}", failure.getClass().getSimpleName());
        }
    }

    private void recoverOne(IMMessage row) {
        try {
            dispatch(row, null);
        } catch (RuntimeException failure) {
            log.warn("分发结果写入中断，等待租约恢复: messageId={}, error={}", row.getMessageId(), failure.getClass().getSimpleName());
        } finally {
            slots.release();
        }
    }

    private IMMessage claim(Query query) {
        query.addCriteria(Criteria.where("recalled").ne(true));
        Instant until = Instant.now().plusSeconds(leaseSeconds);
        // PROCESSING 的下次可抢占时间就是租约到期时间，共用一个部分索引。
        Update claim = new Update().set(STATUS, "PROCESSING").set(OWNER, owner).set(UNTIL, until)
                .set(DUE, until).inc(VERSION, 1L).inc(ATTEMPTS, 1);
        return mongo.findAndModify(query, claim, FindAndModifyOptions.options().returnNew(true), IMMessage.class);
    }

    private void dispatch(IMMessage row, ChatMessage.MsgBody persisted) {
        int attempt = row.getDispatch().attempts();
        if (attempt > retrySeconds.length + 1) {
            // 最后一次尝试也可能在交接中宕机，不能无限续借。
            dead(row, "LeaseExpired");
            return;
        }
        try {
            transport.dispatch(persisted != null ? persisted : assembler.assemble(row));
        } catch (RuntimeException failure) {
            String error = failure.getClass().getSimpleName();
            if (attempt > retrySeconds.length) {
                dead(row, error);
            } else {
                long delay = Math.round(retrySeconds[attempt - 1] * 1000.0 * ThreadLocalRandom.current().nextDouble(0.8, 1.2));
                Instant next = Instant.now().plusMillis(delay);
                if (finish(row, new Update().set(STATUS, "RETRY").set(DUE, next).set(ERROR, error))) {
                    log.warn("消息分发待重试: messageId={}, attempt={}, next={}, error={}", row.getMessageId(), attempt, next, error);
                }
            }
            return;
        }
        finish(row, new Update().set(STATUS, "DISPATCHED").unset(DUE).unset(ERROR));
    }

    private void dead(IMMessage row, String error) {
        if (finish(row, new Update().set(STATUS, "DEAD").unset(DUE).set(ERROR, error))) {
            log.error("消息分发进入死信: messageId={}, error={}", row.getMessageId(), error);
        }
    }

    private boolean finish(IMMessage row, Update result) {
        // 同一进程内也可能有新租约；必须同时检查版本，不能覆盖撤回或接管后的结果。
        Query owned = Query.query(Criteria.where("message_id").is(row.getMessageId()).and(STATUS).is("PROCESSING")
                .and(OWNER).is(owner).and(VERSION).is(row.getDispatch().leaseVersion()).and("recalled").ne(true));
        return mongo.updateFirst(owned, result.unset(OWNER).unset(UNTIL), IMMessage.class).getModifiedCount() == 1;
    }

    /** 仅将死信放回补偿扫描，不绕过普通分发的权限校验或直接发送正文。 */
    public boolean replay(String messageId, String operator) {
        Query dead = Query.query(Criteria.where("message_id").is(messageId).and(STATUS).is("DEAD").and("recalled").ne(true));
        Instant now = Instant.now();
        Update reset = new Update().set(STATUS, "RETRY").set(DUE, now).set(ATTEMPTS, 0)
                .set("dispatch.lastReplayBy", operator).set("dispatch.lastReplayAt", now).inc("dispatch.replays", 1);
        boolean queued = mongo.updateFirst(dead, reset, IMMessage.class).getModifiedCount() == 1;
        log.info("管理员重放消息死信: operator={}, messageId={}, queued={}", operator, messageId, queued);
        return queued;
    }
}
