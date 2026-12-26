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
import io.github.xiaotang.novartc.server.social.SocialPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Set;

import static io.github.xiaotang.novartc.server.social.constants.SocialEventConstants.EVENT_ID_PREFIX;
import static io.github.xiaotang.novartc.server.social.constants.SocialEventConstants.EVENT_SENDER;
import static io.github.xiaotang.novartc.server.social.constants.SocialEventConstants.POST_ID_PATTERN;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.FEED;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.INVALIDATE;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.NOTICE;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.READ;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.REFRESH;

/** 生产、消费和本地直投共用当前可见范围；查询异常必须交给上层重试。 */
@Component
@RequiredArgsConstructor
public class ChatDeliveryGuard {
    private final IMMessageRepository messages;
    private final ImSingleChatMapper singleChats;
    private final GroupManagementService groups;
    private final LocalSessionDispatcher sessions;
    private final ObjectProvider<SocialPolicy> socialPolicy;

    public static boolean isBody(ChatMessage.MsgBody message) {
        return ChatProtocol.BODY_TYPES.contains(message.getMessageType());
    }

    public Set<String> visibleTargets(ChatMessage.MsgBody message) {
        if (message.getMessageType() == ChatMessage.MessageType.SOCIAL_EVENT) return socialTargets(message);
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

    /** 领取任务和远端 MQ 消费之间可能发生删帖或拉黑。失效提示不携带目标，不能按新权限丢弃。 */
    private Set<String> socialTargets(ChatMessage.MsgBody message) {
        String target = message.getSingleChatInfo().getUser2Id();
        var event = message.getSocialEvent();
        if (target.isBlank() || message.getIsGroup() || message.hasGroupChatInfo()
                || !message.getSingleChatInfo().getChatId().isEmpty() || !EVENT_SENDER.equals(message.getSender().getUserId())
                || event.getEventId().isBlank() || !message.getMessageId().equals(EVENT_ID_PREFIX + event.getEventId())) return Set.of();
        String id = event.getPostId();
        if (!id.isEmpty() && !POST_ID_PATTERN.matcher(id).matches()) return Set.of();
        boolean allowed = switch (event.getKind()) {
            case INVALIDATE, READ -> id.isEmpty();
            case FEED -> !id.isEmpty() && socialPolicy.getObject().canReceiveFeed(target, id);
            case NOTICE, REFRESH -> id.isEmpty() || socialPolicy.getObject().canRead(target, id);
            default -> false;
        };
        return allowed ? Set.of(target) : Set.of();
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
