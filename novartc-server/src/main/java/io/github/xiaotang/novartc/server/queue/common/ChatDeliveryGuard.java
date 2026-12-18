package io.github.xiaotang.novartc.server.queue.common;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.xiaotang.novartc.server.entity.mongodb.IMMessage;
import io.github.xiaotang.novartc.server.entity.mysql.ImSingleChat;
import io.github.xiaotang.novartc.server.mapper.ImSingleChatMapper;
import io.github.xiaotang.novartc.server.netty.LocalSessionDispatcher;
import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.github.xiaotang.novartc.server.proto.ChatProtocol;
import io.github.xiaotang.novartc.server.repository.mongodb.IMMessageRepository;
import io.github.xiaotang.novartc.server.service.GroupManagementService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Set;

/** 生产、消费和本地直投共用当前可见范围；查询异常必须交给上层重试。 */
@Component
@RequiredArgsConstructor
public class ChatDeliveryGuard {
    private final IMMessageRepository messages;
    private final ImSingleChatMapper singleChats;
    private final GroupManagementService groups;
    private final LocalSessionDispatcher sessions;

    public static boolean isBody(ChatMessage.MsgBody message) {
        return ChatProtocol.BODY_TYPES.contains(message.getMessageType());
    }

    public Set<String> visibleTargets(ChatMessage.MsgBody message) {
        if (isBody(message)) {
            String id = message.getMessageId();
            if (id.isBlank()) throw new IllegalArgumentException("缺少正文消息标识");
            IMMessage stored = messages.findDeliveryRoute(id);
            if (stored == null) throw new IllegalStateException("未找到持久化消息: " + id);
            if (Boolean.TRUE.equals(stored.getRecalled())) return Set.of();
            if (!matchesRoute(message, stored)) throw new IllegalStateException("正文消息路由不匹配: " + id);
            if (!message.getIsGroup() && !activeSingleChat(stored)) return Set.of();
        } else if (message.getMessageType() == ChatMessage.MessageType.UNRECOGNIZED) {
            return Set.of();
        }
        if (message.getIsGroup()) {
            var info = message.getGroupChatInfo();
            return groups.activeMembers(info.getGroupId(), info.getChatId());
        }
        String target = message.getSingleChatInfo().getUser2Id();
        // 其他发送端也需要正文才能应用回执；控制帧仍只发给指定账号。
        if (isBody(message) || message.getMessageType() == ChatMessage.MessageType.RECALL) {
            String sender = message.getSender().getUserId();
            if (!sender.isBlank() && !target.isBlank() && !sender.equals(target)) return Set.of(sender, target);
        }
        return target.isBlank() ? Set.of() : Set.of(target);
    }

    private boolean matchesRoute(ChatMessage.MsgBody message, IMMessage stored) {
        if (!message.getMessageType().name().equals(stored.getMessageType())
                || !message.getSender().getUserId().equals(stored.getSenderId())
                || !Boolean.valueOf(message.getIsGroup()).equals(stored.getIsGroup())) return false;
        if (message.getIsGroup()) {
            var info = message.getGroupChatInfo();
            return info.getChatId().equals(stored.getChatId()) && info.getGroupId().equals(stored.getGroupId());
        }
        var info = message.getSingleChatInfo();
        return info.getChatId().equals(stored.getChatId()) && info.getUser1Id().equals(stored.getSenderId())
                && info.getUser2Id().equals(stored.getTargetUserId());
    }

    private boolean activeSingleChat(IMMessage stored) {
        ImSingleChat chat = singleChats.selectOne(new LambdaQueryWrapper<ImSingleChat>()
                .eq(ImSingleChat::getChatId, stored.getChatId()).eq(ImSingleChat::getIsDeleted, false));
        String sender = stored.getSenderId();
        String target = stored.getTargetUserId();
        return chat != null && ((sender.equals(chat.getUser1Id()) && target.equals(chat.getUser2Id()))
                || (sender.equals(chat.getUser2Id()) && target.equals(chat.getUser1Id())));
    }

    public void deliverLocal(ChatMessage.MsgBody message) {
        send(message, visibleTargets(message));
    }

    /** MQ 头或之前的路由快照只能缩小接收范围，不能作为授权依据。 */
    public void deliverLocal(ChatMessage.MsgBody message, Set<String> candidates) {
        if (candidates.isEmpty()) return;
        Set<String> allowed = visibleTargets(message);
        send(message, candidates.stream().filter(allowed::contains).toList());
    }

    private void send(ChatMessage.MsgBody message, Collection<String> users) {
        if (isBody(message)) {
            sessions.sendChatBody(users, message);
        } else {
            users.forEach(user -> sessions.sendToUser(user, message));
        }
    }
}
