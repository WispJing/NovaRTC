package io.github.xiaotang.novartc.server.controller;

import io.github.xiaotang.novartc.server.dto.ChatDeliveryRequest;
import io.github.xiaotang.novartc.server.dto.ChatHistoryPageVO;
import io.github.xiaotang.novartc.server.dto.ChatHistoryRequest;
import io.github.xiaotang.novartc.server.dto.ChatHistorySyncPage;
import io.github.xiaotang.novartc.server.dto.ChatHistorySyncRequest;
import io.github.xiaotang.novartc.server.dto.ChatInfoVO;
import io.github.xiaotang.novartc.server.dto.ChatMessageStatusRequest;
import io.github.xiaotang.novartc.server.dto.ChatMessageStatusVO;
import io.github.xiaotang.novartc.server.dto.ChatMuteRequest;
import io.github.xiaotang.novartc.server.dto.ChatPinRequest;
import io.github.xiaotang.novartc.server.dto.ChatReadRequest;
import io.github.xiaotang.novartc.server.dto.ChatReadIdsRequest;
import io.github.xiaotang.novartc.server.dto.ChatRecallRequest;
import io.github.xiaotang.novartc.server.monitor.ReliabilityMetrics;
import io.github.xiaotang.novartc.server.service.ChatService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * IM 会话控制器，提供会话列表、历史消息和已读回执接口。
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/chat")
public class ChatController {
    private final ChatService chatService;
    private final ReliabilityMetrics metrics;

    /** 登录端批量上报匿名计数，不携带会话、消息标识或正文。 */
    @PostMapping("/reliability")
    public boolean reliability(@RequestBody ReliabilityMetrics.Report report) {
        return metrics.report(report);
    }

    /**
     * 查询当前登录用户的会话列表。
     */
    @PostMapping("/list")
    public List<ChatInfoVO> chatList() {
        return chatService.chatList();
    }

    /** 设置当前用户在指定会话的免打扰状态。 */
    @PostMapping("/mute")
    public boolean setMuted(@RequestBody ChatMuteRequest request) {
        return chatService.setMuted(request.chatId(), request.muted());
    }

    /** 设置当前用户在指定会话的置顶状态。 */
    @PostMapping("/pin")
    public boolean setPinned(@RequestBody ChatPinRequest request) {
        return chatService.setPinned(request.chatId(), request.pinned());
    }

    /**
     * 查询指定会话的历史消息。
     */
    @PostMapping("/history")
    public ChatHistoryPageVO history(@RequestBody ChatHistoryRequest request) {
        return chatService.history(request.getChatId(), request.getBeforeChatSeq(), request.getLimit());
    }

    /**
     * 查询历史消息快照，不修改已读状态。
     */
    @PostMapping("/history/snapshot")
    public ChatHistoryPageVO historySnapshot(@RequestBody ChatHistoryRequest request) {
        return chatService.historySnapshot(request.getChatId(), request.getBeforeChatSeq(), request.getLimit());
    }

    /** 仅核对本人消息的持久化结果，不改变已读状态。 */
    @PostMapping("/message/status")
    public List<ChatMessageStatusVO> messageStatus(@RequestBody ChatMessageStatusRequest request) {
        return chatService.messageStatus(request.chatId(), request.clientMessageIds());
    }

    /** 客户端按会话增量同步，不产生已读回执。 */
    @PostMapping("/history/sync")
    public ChatHistorySyncPage historySync(@RequestBody ChatHistorySyncRequest request) {
        return chatService.historySync(request);
    }

    /** 送达不代表阅读；响应不区分首次、重复或不可见的消息。 */
    @PostMapping("/delivery")
    public boolean delivery(@RequestBody ChatDeliveryRequest request) {
        chatService.confirmDelivery(request.chatId(), request.messageIds(), request.deviceId());
        return true;
    }

    /**
     * 将指定会话标记为已读。
     */
    @PostMapping("/read")
    public void markRead(@RequestBody ChatReadRequest request) {
        chatService.markRead(request.getChatId(), request.getThroughMessageId());
    }

    /** 只标记到指定消息，独立路由避免旧服务端忽略边界而误标全部。 */
    @PostMapping("/read/through")
    public List<String> markReadThrough(@RequestBody ChatReadRequest request) {
        if (request.getThroughMessageId() == null || request.getThroughMessageId().isBlank()) {
            throw new io.github.xiaotang.novartc.common.exception.ApplicationException("已读边界不能为空");
        }
        chatService.markRead(request.getChatId(), request.getThroughMessageId());
        return chatService.unreadMessageIds(request.getChatId());
    }

    /** 读取未读消息 ID 快照，不改变已读状态。 */
    @PostMapping("/read/unread-ids")
    public List<String> unreadMessageIds(@RequestBody ChatReadRequest request) {
        return chatService.unreadMessageIds(request.getChatId());
    }

    /** 仅标记本次显式提交的消息，旧路由保留原语义。 */
    @PostMapping("/read/ids")
    public List<String> markReadIds(@RequestBody ChatReadIdsRequest request) {
        return chatService.markReadIds(request.getChatId(), request.getMessageIds());
    }

    /**
     * 撤回当前用户 2 分钟内发送的消息。
     */
    @PostMapping("/recall")
    public void recall(@RequestBody ChatRecallRequest request) {
        chatService.recall(request.getChatId(), request.getMessageId());
    }
}
