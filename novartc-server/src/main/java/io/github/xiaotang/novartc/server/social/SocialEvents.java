package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.github.xiaotang.novartc.server.queue.ChatDispatchService;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import static io.github.xiaotang.novartc.server.social.constants.SocialEventConstants.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.ENABLED_PROPERTY;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.INVALIDATE;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.PENDING;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.READ;

/** 业务事务仅写提示，交接在专用线程执行；中断后由同一份发件箱恢复。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SocialEvents {
    @Value(ENABLED_PROPERTY) private boolean enabled;
    private final SqlSessionTemplate db;
    private final PlatformTransactionManager transactionManager;
    private final ChatDispatchService transport;
    private final ScheduledExecutorService workers = Executors.newScheduledThreadPool(4,
            Thread.ofPlatform().daemon().name(WORKER_PREFIX, 0).factory());
    private final Semaphore slots = new Semaphore(4);

    private record Target(String recipient, String kind, Long postId) {}
    private record NewEvent(String id, Target target) {}
    private record Enqueue(List<NewEvent> rows, String pending) {}
    private record Cursor(String id, String recipient, String kind, String state) {}
    private record Result(Event event, String state, int delay, String pending) {}
    private record Replay(String id, String pending, String dead) {}
    public record Event(String id, String recipient, String kind, String postId, long version, int attempt) {}

    /** 同一事务内合并同用户、同类型、同目标的重复刷新，撤权提示不得携带原对象 ID。 */
    @Transactional(rollbackFor = Exception.class)
    public void send(String recipientId, String kind, String postId) {
        if (recipientId == null || recipientId.isBlank() || kind == null || !EVENT_KINDS.contains(kind)) {
            throw new IllegalArgumentException(INVALID_EVENT);
        }
        Long target = postId == null || postId.isBlank() || INVALIDATE.equals(kind) || READ.equals(kind)
                ? null : Long.valueOf(postId);
        Batch batch = TransactionSynchronizationManager.getSynchronizations().stream()
                .filter(Batch.class::isInstance).map(Batch.class::cast).findFirst().orElseGet(() -> {
                    Batch created = new Batch();
                    TransactionSynchronizationManager.registerSynchronization(created);
                    return created;
                });
        batch.targets.add(new Target(recipientId, kind, target));
    }

    private class Batch implements TransactionSynchronization {
        private final Set<Target> targets = new LinkedHashSet<>();

        @Override
        public int getOrder() {
            // 在 MyBatis 的 SqlSessionSynchronization 刷写前补齐发件箱。
            return 0;
        }

        @Override
        public void beforeCommit(boolean readOnly) {
            if (readOnly) throw new IllegalStateException(READ_ONLY_EVENT);
            var rows = targets.stream().map(target -> new NewEvent(UUID.randomUUID().toString(), target)).toList();
            for (int first = 0; first < rows.size(); first += 200) {
                db.insert(ENQUEUE, new Enqueue(rows.subList(first, Math.min(first + 200, rows.size())), PENDING));
            }
        }

        @Override
        public void afterCommit() {
            wake();
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!enabled) return;
        workers.scheduleWithFixedDelay(this::wake, 0, 1, TimeUnit.SECONDS);
        workers.scheduleWithFixedDelay(this::archive, 1, 10, TimeUnit.MINUTES);
    }

    @PreDestroy
    public void stop() {
        workers.shutdown();
    }

    private void wake() {
        if (!slots.tryAcquire()) return;
        try {
            workers.execute(() -> {
                try {
                    TransactionTemplate transaction = new TransactionTemplate(transactionManager);
                    for (int i = 0; i < 128 && !workers.isShutdown(); i++) {
                        Event event = transaction.execute(status -> claim());
                        if (event == null) return;
                        dispatch(event);
                    }
                } catch (RuntimeException e) {
                    log.error(RECOVERY_LOG, e.getClass().getSimpleName());
                } finally {
                    slots.release();
                }
            });
        } catch (RejectedExecutionException stopped) {
            slots.release();
        }
    }

    /** MySQL 8 跳过其他实例已锁定的任务。短事务只做领取和版本分配，不跨网络调用持锁。 */
    private Event claim() {
        Event event = db.selectOne(NEXT_DUE, PENDING);
        if (event == null) return null;
        if (event.version() == 0) {
            String cursor = CURSOR_FORMAT.formatted(event.kind(), event.recipient());
            db.insert(BUMP_CURSOR, new Cursor(cursor, event.recipient(), event.kind(), CURSOR_STATE));
            long version = db.selectOne(GET_VERSION, cursor);
            event = new Event(event.id(), event.recipient(), event.kind(), event.postId(), version, event.attempt());
        }
        db.update(CLAIM, event);
        return event;
    }

    private void dispatch(Event event) {
        ChatMessage.SocialEvent.Builder payload = ChatMessage.SocialEvent.newBuilder()
                .setEventId(event.id()).setKind(event.kind()).setScope(event.kind()).setVersion(event.version());
        if (event.postId() != null) payload.setPostId(event.postId());
        ChatMessage.MsgBody frame = ChatMessage.MsgBody.newBuilder()
                .setMessageId(EVENT_ID_PREFIX + event.id()).setMessageType(ChatMessage.MessageType.SOCIAL_EVENT)
                .setTimestamp(Instant.now().toEpochMilli()).setSender(ChatMessage.User.newBuilder().setUserId(EVENT_SENDER))
                .setSingleChatInfo(ChatMessage.SingleChatInfo.newBuilder().setUser1Id(EVENT_SENDER).setUser2Id(event.recipient()))
                .setSocialEvent(payload).build();
        try {
            transport.dispatch(frame);
        } catch (RuntimeException failure) {
            boolean dead = event.attempt() >= 10;
            int delay = 1 << Math.min(9, event.attempt() - 1);
            db.update(DEFER, new Result(event, dead ? DEAD_STATE : PENDING, delay, PENDING));
            if (dead) log.error(DEAD_LOG, event.id(), failure.getClass().getSimpleName());
            else log.warn(RETRY_LOG, event.id(), event.attempt());
            return;
        }
        db.update(COMPLETE, new Result(event, SENT_STATE, 0, PENDING));
    }

    /** 仅供授权运维流程调用，保留 ID 和原版本，客户端可对部分交接成功的旧事件去重。 */
    public boolean replay(String eventId) {
        int count = db.update(REPLAY, new Replay(eventId, PENDING, DEAD_STATE));
        if (count > 0) wake();
        return count > 0;
    }

    private void archive() {
        try {
            db.delete(ARCHIVE, SENT_STATE);
        } catch (RuntimeException failure) {
            log.warn(ARCHIVE_LOG, failure.getClass().getSimpleName());
        }
    }
}
