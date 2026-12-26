package io.github.xiaotang.novartc.server.hermes.memory;

import java.util.List;

/**
 * 长期记忆端口。scope及speaker必须由已认证业务上下文提供，不能采信模型参数。
 */
public interface MemoryPort {
    record Scope(String environment, String botId, String chatId) {
    }

    record Entry(String id, String text, String speakerId, List<String> sourceMessageIds) {
    }

    List<Entry> search(Scope scope, String query, int limit, long deadlineEpochMs);

    void add(Scope scope, String messageId, String speakerId, String text, long deadlineEpochMs);

    String generation(Scope scope, long deadlineEpochMs);

    void add(Scope scope, String messageId, String speakerId, String text, String expectedGeneration, long deadlineEpochMs);

    List<Entry> list(Scope scope, String speakerId, long deadlineEpochMs);

    void deleteSpeaker(Scope scope, String speakerId, long deadlineEpochMs);

    void clear(Scope scope, long deadlineEpochMs);

    void invalidateSource(Scope scope, String messageId, long deadlineEpochMs);

    void setOptOut(Scope scope, String speakerId, boolean optedOut, long deadlineEpochMs);

    boolean isOptedOut(Scope scope, String speakerId, long deadlineEpochMs);
}
