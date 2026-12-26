package io.github.xiaotang.novartc.server.service;

import io.github.xiaotang.novartc.common.util.JacksonUtil;
import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.github.xiaotang.novartc.server.proto.ChatProtocol;
import io.github.xiaotang.novartc.server.queue.ChatDispatchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * 无会话 SYSTEM 控制帧，复用本机及跨节点定向路由，不写消息历史。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class RealtimeEventService {
    private final ObjectProvider<ChatDispatchService> dispatch;

    public void send(String targetUserId, String type, Object payload) {
        if (targetUserId == null || targetUserId.isBlank()) return;
        try {
            String json = JacksonUtil.toJson(Map.of("type", type, "payload", payload));
            dispatch.getObject().dispatch(ChatMessage.MsgBody.newBuilder()
                    .setMessageId(ChatProtocol.REALTIME_ID_PREFIX + UUID.randomUUID())
                    .setMessageType(ChatMessage.MessageType.SYSTEM)
                    .setTimestamp(Instant.now().toEpochMilli())
                    .setSender(ChatMessage.User.newBuilder().setUserId("system"))
                    .setSingleChatInfo(ChatMessage.SingleChatInfo.newBuilder().setUser2Id(targetUserId))
                    .setTextContent(ChatMessage.TextContent.newBuilder().setText(json)).build());
        } catch (RuntimeException e) {
            log.warn("实时事件分发失败 type={}, userId={}", type, targetUserId, e);
        }
    }

    public void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publish(action);
                }
            });
        } else {
            publish(action);
        }
    }

    private void publish(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            log.warn("业务已提交，实时事件生成失败", e);
        }
    }
}
