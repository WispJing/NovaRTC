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

    /**
     * 从同步水位之后按序号升序读取，允许序号不连续。
     */
    List<IMMessage> findAfter(String chatId, long afterChatSeq, int limit);

    /**
     * 与正向页相同的序号范围，撤回占位仍计入已提交消息。
     */
    long countThrough(String chatId, long throughChatSeq);

    Map<String, IMMessage> findLatestByChatIds(List<String> chatIds);

    List<String> findOtherUserMessageIds(String chatId, String currentUserId, Long throughChatSeq);

    void forEachOtherUserMessageIdBatch(String chatId, String currentUserId, Long throughChatSeq,
                                        int batchSize, Consumer<List<String>> consumer);

    Map<String, List<String>> findOtherUserMessageIdsByChatIds(List<String> chatIds, String currentUserId);

    /**
     * 批量查询未撤回、由他人发送且提及当前用户的群消息 ID。
     */
    Map<String, List<String>> findMentionMessageIdsByChatIds(List<String> groupChatIds, String currentUserId);

    List<IMMessage> findByChatIdAndMessageIds(String chatId, List<String> messageIds);

    /**
     * 只返回本批首次确认且尚未撤回的消息标识。
     */
    List<String> confirmDelivery(String chatId, String senderId, String recipientId,
                                 List<String> messageIds, IMMessage.Delivery delivery, String deviceHash);

    /**
     * 通过文档主键批量读取本人消息的确认字段，排除正文及附件。
     */
    List<IMMessage> findSendResults(String chatId, String senderId, List<String> documentIds);

    /**
     * 仅查询当前会话内构建引用摘要所需的字段，保留撤回状态。
     */
    Map<String, IMMessage> findReplySources(String chatId, List<String> messageIds);

    IMMessage findByMessageId(String messageId);

    /**
     * 投递前只核对撤回及路由，不回读正文。
     */
    IMMessage findDeliveryRoute(String messageId);
}
