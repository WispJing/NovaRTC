package io.github.xiaotang.novartc.server.queue.common;

import io.github.xiaotang.novartc.server.entity.mongodb.IMMessage;
import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.github.xiaotang.novartc.server.repository.mongodb.IMMessageRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** 投递正文前检查撤回状态；查询失败或记录缺失时禁止投递。 */
@Component
@RequiredArgsConstructor
public class ChatDeliveryGuard {
    private static final Logger log = LoggerFactory.getLogger(ChatDeliveryGuard.class);
    private final IMMessageRepository messages;

    public boolean mayDeliver(ChatMessage.MsgBody message) {
        switch (message.getMessageType()) {
            case SYSTEM, PING, PONG, AUTH, PRESENCE, FRIEND_REQUEST, RECALL -> {
                return true;
            }
            case TEXT, IMAGE, VIDEO, AUDIO, FILE, TEXT_AND_IMAGE -> {
                String messageId = message.getMessageId();
                if (messageId.isBlank()) {
                    log.warn("消息投递已阻止：缺少消息标识，实时投递可能丢失");
                    return false;
                }
                try {
                    IMMessage stored = messages.findByMessageId(messageId);
                    if (stored == null) {
                        log.warn("消息投递已阻止：未找到持久化记录 messageId={}，实时投递可能丢失", messageId);
                        return false;
                    }
                    return !Boolean.TRUE.equals(stored.getRecalled());
                } catch (RuntimeException e) {
                    log.error("消息撤回状态查询失败，已阻止正文投递 messageId={}；广播模式可能丢失实时投递", messageId, e);
                    return false;
                }
            }
            default -> {
                log.warn("消息投递已阻止：未知消息类型 type={}", message.getMessageTypeValue());
                return false;
            }
        }
    }
}
