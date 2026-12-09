package io.github.xiaotang.novartc.server.repository.mongodb;

import io.github.xiaotang.novartc.server.entity.mongodb.IMMessage;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Created on 2026/3/24 10:20
 *
 * @author tangj
 * @description
 */
public interface IMMessageRepository extends BaseMongoDao<IMMessage> {
    List<IMMessage> findHistory(String chatId, Long beforeChatSeq, int limit);

    Map<String, IMMessage> findLatestByChatIds(List<String> chatIds);

    List<String> findOtherUserMessageIds(String chatId, String currentUserId, Long throughChatSeq);

    void forEachOtherUserMessageIdBatch(String chatId, String currentUserId, Long throughChatSeq,
                                        int batchSize, Consumer<List<String>> consumer);

    Map<String, List<String>> findOtherUserMessageIdsByChatIds(List<String> chatIds, String currentUserId);

    List<IMMessage> findByChatIdAndMessageIds(String chatId, List<String> messageIds);

    IMMessage findByMessageId(String messageId);
}
