package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.util.StringUtil;
import io.github.xiaotang.novartc.server.mapper.SocialEventMapper;
import io.github.xiaotang.novartc.server.mapper.SocialEventMapper.*;
import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.github.xiaotang.novartc.server.queue.ChatDispatchService;
import io.github.xiaotang.novartc.server.queue.rocketmq.SocialTransactionProducer;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static io.github.xiaotang.novartc.server.social.constants.SocialEventConstants.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.*;

/**
 * 同事务保存提示和预发送 MQ 消息，消费者凭事件 ID 交接。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SocialEvents {
    private final Optional<SocialTransactionProducer> producer;
    private final SocialEventMapper eventMapper;
    private final PlatformTransactionManager transactionManager;
    private final ChatDispatchService transport;
    private final ScheduledExecutorService workers = Executors.newScheduledThreadPool(4,
            Thread.ofPlatform().daemon().name(WORKER_PREFIX, 0).factory());

    public record Event(String id, String recipient, String kind, String postId, long version, int attempt) {
    }

    /**
     * 同一事务内合并同用户、同类型、同目标的重复刷新，撤权提示不得携带原对象 ID。
     */
    @Transactional(rollbackFor = Exception.class)
    public void send(String recipientId, String kind, String postId) {
        if (recipientId == null || recipientId.isBlank() || kind == null || !EVENT_KINDS.contains(kind)) {
            throw new IllegalArgumentException(INVALID_EVENT);
        }
        String target = postId == null || postId.isBlank() || INVALIDATE.equals(kind) || READ.equals(kind)
                ? null : SocialPage.id(postId);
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
            // 所有事务按相同顺序锁定栏目水位，避免交叉通知互锁。
            var rows = targets.stream().sorted(Comparator.comparing(Target::recipient).thenComparing(Target::kind)).toList();
            for (int first = 0; first < rows.size(); first += MESSAGE_SIZE) {
                var part = allocate(rows.subList(first, Math.min(first + MESSAGE_SIZE, rows.size())));
                eventMapper.enqueue(new Enqueue(part, waitingState()));
                submit(part.stream().map(NewEvent::id).toList());
            }
        }
    }

    private record Scope(String recipient, String kind) {
    }

    // 业务提交即能通过 /sync 看到变更，不依赖 MQ 交接时机。每条目标占一个版本，按批末水位倒推。
    private List<NewEvent> allocate(List<Target> targets) {
        var allocation = new Allocation(targets.stream()
                .map(t -> new Cursor(StringUtil.uuid32(), t.recipient(), t.kind())).toList(), CURSOR_STATE);
        eventMapper.bumpCursors(allocation);
        var versions = new HashMap<Scope, Long>();
        for (var head : eventMapper.allocated(allocation)) {
            versions.put(new Scope(head.recipient(), head.kind()), head.version());
        }
        var rows = new ArrayList<NewEvent>(targets.size());
        for (var target : targets.reversed()) {
            var scope = new Scope(target.recipient(), target.kind());
            long version = versions.get(scope);
            versions.put(scope, version - 1);
            rows.add(new NewEvent(StringUtil.uuid32(), target, version));
        }
        return rows.reversed();
    }

    private String waitingState() {
        return producer.isPresent() ? QUEUED : PENDING;
    }

    private void submit(List<String> ids) {
        if (producer.isPresent()) {
            producer.get().prepare(ids);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                ids.forEach(id -> scheduleLocal(id, 0));
            }
        });
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        // 仅启动时接管旧版或单机模式遗留的 PENDING，不重发由 Broker 管理的 QUEUED。
        String after = null;
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        while (true) {
            List<String> ids = eventMapper.pendingIds(new Page(after, PENDING, MESSAGE_SIZE));
            if (ids.isEmpty()) break;
            if (producer.isPresent()) {
                transaction.executeWithoutResult(status -> {
                    List<String> acquired = ids.stream()
                            .filter(id -> eventMapper.replay(new Replay(id, QUEUED, PENDING)) == 1).toList();
                    if (!acquired.isEmpty()) submit(acquired);
                });
            } else {
                ids.forEach(id -> scheduleLocal(id, 0));
            }
            after = ids.getLast();
            if (ids.size() < MESSAGE_SIZE) break;
        }
        workers.scheduleWithFixedDelay(this::archive, 1, 10, TimeUnit.MINUTES);
    }

    @PreDestroy
    public void stop() {
        workers.shutdown();
    }

    private void scheduleLocal(String id, int retry) {
        if (workers.isShutdown()) return;
        long delay = retry == 0 ? 0 : 1L << Math.min(9, retry - 1);
        workers.schedule(() -> {
            try {
                deliver(id);
            } catch (RuntimeException failure) {
                log.warn(RETRY_LOG, id, retry, failure);
                scheduleLocal(id, retry + 1);
            }
        }, delay, TimeUnit.SECONDS);
    }

    /**
     * 已完成的 ID 直接确认；租约仍有效时不能确认，否则前一个消费者宕机会丢失事件。
     */
    public void deliver(String id) {
        Event event = new TransactionTemplate(transactionManager).execute(status -> claim(id));
        if (event == null) return;
        try {
            dispatch(event);
        } catch (RuntimeException failure) {
            boolean dead = producer.isEmpty() && event.attempt() >= 10;
            eventMapper.defer(new Result(event, dead ? DEAD_STATE : waitingState(), waitingState()));
            throw failure;
        }
        eventMapper.complete(new Result(event, SENT_STATE, waitingState()));
    }

    private Event claim(String id) {
        Event event = eventMapper.lockEvent(new Lookup(id, waitingState()));
        if (event == null) return null;
        if (event.attempt() == 0) throw new IllegalStateException(BUSY);
        if (event.version() == 0) {
            // 仅旧版未分配水位的存量事件走此分支。
            long version = allocate(List.of(new Target(event.recipient(), event.kind(), event.postId()))).getFirst().version();
            event = new Event(event.id(), event.recipient(), event.kind(), event.postId(), version, event.attempt());
        }
        eventMapper.claim(event);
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
        transport.dispatch(frame);
    }

    /**
     * 仅供授权运维流程调用，保留 ID 和原版本，客户端可对部分交接成功的旧事件去重。
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean replay(String eventId) {
        int count = eventMapper.replay(new Replay(eventId, waitingState(), DEAD_STATE));
        if (count > 0) submit(List.of(eventId));
        return count > 0;
    }

    private void archive() {
        try {
            eventMapper.archive(SENT_STATE);
        } catch (RuntimeException failure) {
            log.warn(ARCHIVE_LOG, failure.getClass().getSimpleName());
        }
    }
}
