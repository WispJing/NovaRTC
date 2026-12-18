package io.github.xiaotang.novartc.server.service;

import io.github.xiaotang.novartc.server.dto.ChatInfoVO;
import io.github.xiaotang.novartc.server.dto.ChatHistoryPageVO;
import io.github.xiaotang.novartc.server.dto.ChatHistorySyncPage;
import io.github.xiaotang.novartc.server.dto.ChatHistorySyncRequest;
import io.github.xiaotang.novartc.server.dto.ChatMessageStatusVO;

import java.util.List;

/**
 * IM 会话服务，负责会话列表、历史消息和已读状态查询。
 */
public interface ChatService {
    /**
     * 查询当前用户的会话列表。
     */
    List<ChatInfoVO> chatList();

    /** 更新当前账号的会话免打扰状态并返回保存后的值。 */
    boolean setMuted(String chatId, Boolean muted);

    /** 更新当前账号的会话置顶状态并返回保存后的值。 */
    boolean setPinned(String chatId, Boolean pinned);

    /**
     * 分页查询指定会话的历史消息。
     */
    ChatHistoryPageVO history(String chatId, Long beforeChatSeq, Integer limit);

    /**
     * 分页查询指定会话的历史消息快照，不修改已读状态。
     */
    ChatHistoryPageVO historySnapshot(String chatId, Long beforeChatSeq, Integer limit);

    /** 按服务端序号补齐新消息或核对本地缓存页。 */
    ChatHistorySyncPage historySync(ChatHistorySyncRequest request);

    /** 按请求顺序核对当前用户在指定会话发送的消息。 */
    List<ChatMessageStatusVO> messageStatus(String chatId, List<String> clientMessageIds);

    /** 分设备记录单聊送达，仅账号首次确认通知发送方，不更新已读状态。 */
    void confirmDelivery(String chatId, List<String> messageIds, String deviceId);

    /**
     * 将指定会话中的未读消息标记为已读。
     */
    void markRead(String chatId, String throughMessageId);

    List<String> unreadMessageIds(String chatId);

    List<String> markReadIds(String chatId, List<String> messageIds);

    /**
     * 撤回当前用户在指定会话中 2 分钟内发送的消息，删除关联文件并通知对端。
     */
    void recall(String chatId, String messageId);
}
