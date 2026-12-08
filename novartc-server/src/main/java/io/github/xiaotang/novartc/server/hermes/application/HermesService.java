package io.github.xiaotang.novartc.server.hermes.application;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.xiaotang.novartc.server.entity.mongodb.IMMessage;
import io.github.xiaotang.novartc.server.hermes.adapter.HermesChatAdapter;
import io.github.xiaotang.novartc.server.hermes.config.HermesProperties;
import io.github.xiaotang.novartc.server.hermes.control.HermesAccessService;
import io.github.xiaotang.novartc.server.hermes.llm.JsonOutput;
import io.github.xiaotang.novartc.server.hermes.memory.MemoryPort;
import io.github.xiaotang.novartc.server.hermes.routing.HermesConversation;
import io.github.xiaotang.novartc.server.hermes.state.HermesStateService;
import io.github.xiaotang.novartc.server.hermes.wake.HermesTextPolicy;
import io.github.xiaotang.novartc.server.hermes.wake.HermesWindowStore;
import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/** 默认关闭的异步集成入口。消息入口只提交内存任务，绝不在 IM 线程调用外部服务。 */
@Service
public class HermesService {
    private static final Logger log = LoggerFactory.getLogger(HermesService.class);
    private final HermesProperties properties;
    private final HermesAccessService access;
    private final HermesChatAdapter chat;
    private final HermesTextPolicy texts;
    private final HermesWindowStore windows;
    private final HermesStateService state;
    private final HermesConversation conversation;
    private final MemoryPort memory;
    private final MeterRegistry metrics;
    private final ThreadPoolTaskExecutor executor;
    private final ThreadPoolTaskExecutor memoryExecutor;
    private ScheduledExecutorService poller;

    public HermesService(HermesProperties properties, HermesAccessService access, HermesChatAdapter chat,
                         HermesTextPolicy texts, HermesWindowStore windows, HermesStateService state,
                         HermesConversation conversation, MemoryPort memory, MeterRegistry metrics,
                         @Qualifier("hermesExecutor") ThreadPoolTaskExecutor executor,
                         @Qualifier("hermesMemoryExecutor") ThreadPoolTaskExecutor memoryExecutor) {
        this.properties = properties;
        this.access = access;
        this.chat = chat;
        this.texts = texts;
        this.windows = windows;
        this.state = state;
        this.conversation = conversation;
        this.memory = memory;
        this.metrics = metrics;
        this.executor = executor;
        this.memoryExecutor = memoryExecutor;
    }

    @PostConstruct
    public void start() {
        if (!properties.isEnabled()) return;
        poller = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "HERMES-WINDOW-POLL");
            thread.setDaemon(true);
            return thread;
        });
        poller.scheduleWithFixedDelay(this::poll, 500, 500, TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    public void stop() {
        if (poller != null) poller.shutdownNow();
    }

    public void onPersisted(ChatMessage.MsgBody message) {
        if (!properties.isEnabled() || !message.getIsGroup() || message.getMessageType() != ChatMessage.MessageType.TEXT
                || !properties.getGroups().containsKey(message.getGroupChatInfo().getChatId())) return;
        submit(executor, () -> receive(message.getMessageId()), "intake");
    }

    private void receive(String messageId) {
        try {
            IMMessage message = chat.find(messageId);
            if (!chat.valid(message) || texts.sensitive(message.getMessageText()) || message.getServerTime() == null
                    || System.currentTimeMillis() - message.getServerTime().toEpochMilli()
                    > properties.getRuntime().getDeadlineSeconds() * 1000L) return;
            String chatId = message.getChatId();
            if (!state.markEvent(chatId, messageId)) return;
            metrics.counter("hermes.events", "type", "accepted").increment();
            var policy = access.policy(chatId);
            if (policy == null) return;
            String generation = access.generation(chatId);
            // 与回复是否产生无关；事实候选才进入独立记忆池。
            if (properties.getMemory().isEnabled() && policy.isMemoryWrite() && texts.memoryCandidate(message.getMessageText())) {
                submit(memoryExecutor, () -> remember(messageId, chatId, generation), "memory");
            }
            windows.append(chatId, messageId, message.getChatSeq(), texts.directlyAddressed(message.getMessageText()), generation);
        } catch (RuntimeException failure) {
            fail("intake");
        }
    }

    private void poll() {
        if (!properties.isEnabled()) return;
        for (String chatId : properties.getGroups().keySet()) {
            String owner = null;
            try {
                if (!windows.pending(chatId) || access.policy(chatId) == null) continue;
                owner = state.acquire(chatId);
                if (owner == null) continue;
                final String token = owner;
                executor.execute(() -> run(chatId, token));
            } catch (RuntimeException failure) {
                if (owner != null) {
                    try { state.release(chatId, owner); } catch (RuntimeException ignored) { /* 租期兜底 */ }
                }
                fail("schedule");
            }
        }
    }

    private void run(String chatId, String owner) {
        long started = System.nanoTime();
        try {
            if (!state.owns(chatId, owner)) return;
            String raw = windows.take(chatId);
            if (raw == null || raw.isBlank()) return;
            JsonNode batch = JsonOutput.parse(raw);
            if (!batch.isArray() || batch.size() != 5) return;
            String windowId = batch.get(0).asText();
            String boundaryId = batch.get(1).asText();
            String directId = batch.get(2).asText();
            long deadline = batch.get(3).asLong() + properties.getRuntime().getDeadlineSeconds() * 1000L;
            if (deadline <= System.currentTimeMillis()) return;
            String generation = batch.get(4).asText();
            if (!generation.equals(access.generation(chatId))) return;
            IMMessage boundary = chat.find(boundaryId);
            IMMessage target = directId.isBlank() ? boundary : chat.find(directId);
            if (!chat.valid(boundary) || !chat.valid(target) || !chatId.equals(target.getChatId())) return;
            var policy = access.policy(chatId);
            if (policy == null || !chat.canSpeak(chatId)) return;
            boolean direct = !directId.isBlank() && texts.directlyAddressed(target.getMessageText());
            List<IMMessage> history = chat.history(boundary);
            if (!direct) {
                var followup = state.followup(chatId);
                boolean continuing = followup != null && followup.turns() > 0 && followup.speakerId().equals(target.getSenderId());
                if (!continuing && (!policy.isPassiveEnabled() || policy.getWakeMode() == HermesProperties.WakeMode.MENTION
                        || texts.quiet(policy) || state.cooling(chatId)
                        || (policy.getWakeMode() == HermesProperties.WakeMode.HYBRID && !texts.candidate(target.getMessageText(), policy))
                        || ThreadLocalRandom.current().nextDouble() >= policy.getPassiveProbability())) return;
                long bots = history.stream().filter(m -> properties.getBotId().equals(m.getSenderId())).count();
                if (history.size() >= 5 && bots * 2 >= history.size()) return;
            }
            HermesConversation.Decision decision = conversation.decide(target, history, direct, deadline);
            if (!decision.join()) return;
            if (!direct && !state.allowReply(chatId, decision.followup())) return;
            if (direct && !state.allowReply(chatId, true)) return;
            if (!direct && (!policy.isPassiveEnabled() || policy.getWakeMode() == HermesProperties.WakeMode.MENTION)
                    && !decision.followup()) return;
            if (!direct && !decision.followup() && (texts.quiet(policy) || state.cooling(chatId))) return;
            HermesConversation.Answer answer = conversation.answer(target, history, policy, decision, deadline);
            if (answer == null || !texts.safeReply(answer.text())) return;
            List<String> sources = new java.util.ArrayList<>(answer.sourceMessageIds());
            history.forEach(row -> sources.add(row.getMessageId()));
            // 出站适配器在持久化前后调用fence。耗时DB校验在前，deadline/owner在最后。
            ChatMessage.MsgBody sent = chat.send(chatId, windowId, answer.text(),
                    () -> (direct || decision.followup() || !chat.hasNewerHuman(chatId, boundary.getChatSeq()))
                            && sendable(chatId, owner, generation, target.getMessageId(), sources, answer.sourceMessageIds(), deadline));
            if (sent != null) {
                state.replied(chatId, direct, target.getSenderId(), sent.getMessageId(),
                        texts.redact(target.getMessageText()).substring(0, Math.min(300, texts.redact(target.getMessageText()).length())),
                        answer.emotion());
                metrics.counter("hermes.replies", "type", direct ? "direct" : decision.followup() ? "followup" : "passive").increment();
            }
        } catch (RuntimeException failure) {
            fail("pipeline");
        } finally {
            metrics.timer("hermes.pipeline.duration").record(System.nanoTime() - started, TimeUnit.NANOSECONDS);
            try { state.release(chatId, owner); } catch (RuntimeException ignored) { fail("release"); }
        }
    }

    private boolean sendable(String chatId, String owner, String generation, String targetId,
                             List<String> sourceIds, List<String> memorySourceIds, long deadline) {
        if (System.currentTimeMillis() >= deadline || !chat.valid(chat.find(targetId)) || !chat.canSpeak(chatId)) return false;
        for (String sourceId : sourceIds.stream().distinct().toList()) {
            IMMessage source = chat.find(sourceId);
            if (source == null || !chatId.equals(source.getChatId()) || Boolean.TRUE.equals(source.getRecalled())) return false;
            if (!properties.getBotId().equals(source.getSenderId())
                    && (!access.member(chatId, source.getSenderId())
                    || (memorySourceIds.contains(sourceId) && access.optedOut(chatId, source.getSenderId())))) return false;
        }
        return generation.equals(access.generation(chatId)) && state.owns(chatId, owner)
                && System.currentTimeMillis() < deadline;
    }

    private void remember(String messageId, String chatId, String generation) {
        try {
            IMMessage source = chat.find(messageId);
            var policy = access.policy(chatId);
            if (!chat.valid(source) || policy == null || !policy.isMemoryWrite() || access.memoryBlocked(chatId)
                    || access.optedOut(chatId, source.getSenderId()) || !generation.equals(access.generation(chatId))
                    || !texts.memoryCandidate(source.getMessageText())) return;
            if (!state.reserve(chatId, properties.getBudget().getMemoryUnits())) return;
            long deadline = System.currentTimeMillis() + properties.getRuntime().getDeadlineSeconds() * 1000L;
            var scope = conversation.scope(chatId);
            String memoryGeneration = memory.generation(scope, deadline);
            if (access.optedOut(chatId, source.getSenderId()) || !generation.equals(access.generation(chatId))
                    || Boolean.TRUE.equals(chat.find(messageId).getRecalled())) return;
            memory.add(scope, messageId, source.getSenderId(), source.getMessageText(), memoryGeneration, deadline);
            metrics.counter("hermes.memory.writes").increment();
        } catch (RuntimeException failure) {
            fail("memory_write");
        }
    }

    /** 已落库撤回立即由检索端排除来源；远端物理失效异步执行，不拖慢撤回接口。 */
    public void onRecalled(String chatId, String messageId) {
        if (!properties.isEnabled() || !properties.getMemory().isEnabled() || !properties.getGroups().containsKey(chatId)) return;
        submit(memoryExecutor, () -> {
            try {
                memory.invalidateSource(conversation.scope(chatId), messageId,
                        System.currentTimeMillis() + properties.getMemory().getTimeoutSeconds() * 1000L);
            } catch (RuntimeException failure) { fail("memory_invalidate"); }
        }, "memory");
    }

    private void submit(ThreadPoolTaskExecutor pool, Runnable task, String stage) {
        try { pool.execute(task); } catch (RuntimeException rejected) { fail(stage + "_rejected"); }
    }

    private void fail(String stage) {
        metrics.counter("hermes.failures", "stage", stage).increment();
        // 不记录消息/模型响应/异常cause，以免供应商错误携带凭证和群聊天。
        log.warn("Hermes task did not complete: stage={}", stage);
    }
}
