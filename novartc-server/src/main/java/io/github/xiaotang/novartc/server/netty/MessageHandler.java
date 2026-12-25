package io.github.xiaotang.novartc.server.netty;

import io.github.xiaotang.novartc.common.enums.ExceptionEnum;
import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.server.admin.service.RiskControlService;
import io.github.xiaotang.novartc.server.config.ChatMsgLog;
import io.github.xiaotang.novartc.server.hermes.application.HermesService;
import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.github.xiaotang.novartc.server.proto.ChatProtocol;
import io.github.xiaotang.novartc.server.service.ReliableChatDispatch;
import io.github.xiaotang.novartc.server.service.MessagePersistenceService;
import io.github.xiaotang.novartc.server.service.GroupManagementService;
import io.github.xiaotang.novartc.server.service.UserRelationCacheService;
import io.github.xiaotang.novartc.server.util.MinioUrlResolver;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import static io.github.xiaotang.novartc.server.social.constants.SocialEventConstants.EVENT_SERVER_ONLY;
import static io.github.xiaotang.novartc.server.social.constants.SocialEventConstants.POST_ID_PATTERN;
import static io.github.xiaotang.novartc.server.social.constants.SocialEventConstants.SUBSCRIPTION_LIMIT;

@Component
@ChannelHandler.Sharable
@RequiredArgsConstructor
public class MessageHandler extends SimpleChannelInboundHandler<ChatMessage.MsgBody> {
    private final String busyMessage = "服务繁忙，请稍后重试";

    private final ReliableChatDispatch reliableDispatch;
    private final LocalSessionDispatcher localSessions;
    private final MessagePersistenceService messagePersistenceService;
    private final MinioUrlResolver minioUrlResolver;
    private final UserRelationCacheService userRelationCacheService;
    private final RiskControlService riskControlService;
    private final GroupManagementService groupManagementService;
    private final ImMessageWorkerPool imMessageWorkerPool;
    private final HermesService hermesService;

    @Override
    protected void channelRead0(ChannelHandlerContext ctx,
                                ChatMessage.MsgBody msgBody) {

        Channel channel = ctx.channel();

        String userId = channel.attr(NettyAttributes.USER_ID).get();

        if (userId == null) {
            ChatMsgLog.msgLog.warn("unauthorized message: {}", msgBody);
            channel.close();
            return;
        }

        // 订阅只缩小当前连接的接收范围，实际发送仍由 ChatDeliveryGuard 鉴权。
        if (msgBody.hasSocialSubscription() || msgBody.getMessageType() == ChatMessage.MessageType.SOCIAL_SUBSCRIBE) {
            var ids = msgBody.getSocialSubscription().getPostIdsList();
            if (msgBody.hasSocialSubscription() && msgBody.getMessageType() == ChatMessage.MessageType.SOCIAL_SUBSCRIBE
                    && ids.size() <= SUBSCRIPTION_LIMIT && ids.stream().allMatch(POST_ID_PATTERN.asMatchPredicate())) {
                channel.attr(NettyAttributes.SOCIAL_POSTS).set(java.util.Set.copyOf(ids));
            }
            return;
        }
        // 朋友圈事件只能由服务端构造；同时检查类型和 oneof，拒绝伪装成正文的控制帧。
        if (msgBody.hasSocialEvent() || msgBody.getMessageType() == ChatMessage.MessageType.SOCIAL_EVENT) {
            WebSocketMsgHandler.sendSystemMessage(ctx, EVENT_SERVER_ONLY);
            return;
        }
        // 客户端只允许通过鉴权后的 HTTP 接口确认送达，禁止在正文类型中夹带回执。
        if (msgBody.hasDeliveryAck() || msgBody.getMessageType() == ChatMessage.MessageType.DELIVERY_ACK) {
            WebSocketMsgHandler.sendSystemMessage(ctx, ChatProtocol.DELIVERY_ACK_SERVER_ONLY);
            return;
        }

        switch (msgBody.getMessageType()) {
            case PING -> ChatMsgLog.msgLog.info("receive ping {}", userId);

            case PONG -> ChatMsgLog.msgLog.info("receive pong {}", userId);

            // 业务处理（风控、持久化、分发）移交业务线程池，避免阻塞 Netty IO 线程；
            // 按发送者分桶保证同一用户的消息严格串行
            default -> {
                if (!ChatProtocol.BODY_TYPES.contains(msgBody.getMessageType())) {
                    ChatMsgLog.msgLog.warn("unsupported type {}, from {}", msgBody.getMessageType(), userId);
                    return;
                }
                boolean accepted = imMessageWorkerPool.submit(
                        userId, () -> handleMessage(ctx, msgBody, userId));
                if (!accepted) {
                    WebSocketMsgHandler.sendSystemMessage(ctx, busyMessage);
                }
            }

        }
    }

    private void handleMessage(ChannelHandlerContext ctx, ChatMessage.MsgBody msgBody, String userId) {
        try {
            String riskMessage = riskControlService.validateSendMessage(userId, msgBody);
            if (StringUtils.isNotBlank(riskMessage)) {
                ChatMsgLog.msgLog.warn("message blocked by risk control, sender {}, reason {}", userId, riskMessage);
                WebSocketMsgHandler.sendSystemMessage(ctx, riskMessage);
                return;
            }

            if (msgBody.getIsGroup()) {
                if (!msgBody.hasGroupChatInfo()) {
                    WebSocketMsgHandler.sendSystemMessage(ctx, "群聊信息无效");
                    return;
                }
                String error = groupManagementService.validateSend(userId,
                        msgBody.getGroupChatInfo().getGroupId(), msgBody.getGroupChatInfo().getChatId());
                if (StringUtils.isNotBlank(error)) {
                    WebSocketMsgHandler.sendSystemMessage(ctx, error);
                    return;
                }
            }

            if (!canSendMessage(userId, msgBody)) {
                ChatMsgLog.msgLog.warn("message blocked because sender {} and target {} are not friends",
                        userId,
                        msgBody.hasSingleChatInfo() ? msgBody.getSingleChatInfo().getUser2Id() : "");
                WebSocketMsgHandler.sendSystemMessage(ctx, ExceptionEnum.FRIEND_CHAT_ONLY_FOR_FRIENDS.getContent());
                return;
            }

            MessagePersistenceService.PersistResult result = msgBody.getIsGroup()
                    ? groupManagementService.persistGroupMessage(msgBody, userId)
                    : messagePersistenceService.persistOnce(msgBody, userId);
            // 仅转换出站附件，不改动校验、持久化和重试指纹使用的原始请求。
            ChatMessage.MsgBody persistedMessage = minioUrlResolver.resolveMessageAttachments(result.message());
            if (!result.created()) {
                ctx.writeAndFlush(persistedMessage);
                return;
            }
            ChatMsgLog.msg(persistedMessage);
            // 独立内存队列；提交故障不能影响普通消息回执与分发。
            try {
                hermesService.onPersisted(persistedMessage);
            } catch (RuntimeException ignored) {
                ChatMsgLog.msgLog.warn("Hermes 事件提交失败");
            }
            // 首次回显和发送方多端分发在当前连接共用一次写入；显式重试仍在上方重新回显。
            localSessions.writeOnce(ctx.channel(), persistedMessage);
            reliableDispatch.dispatchNow(persistedMessage);
        } catch (ApplicationException e) {
            WebSocketMsgHandler.sendSystemMessage(ctx, e.getMessage());
        } catch (Exception e) {
            ChatMsgLog.msgLog.error("消息处理异常: userId={}", userId, e);
            WebSocketMsgHandler.sendSystemMessage(ctx, "消息处理失败，请稍后重试");
        }
    }

    private boolean canSendMessage(String currentUserId, ChatMessage.MsgBody msgBody) {
        if (msgBody.getIsGroup()) {
            return true;
        }
        if (!msgBody.hasSingleChatInfo()) {
            return false;
        }

        String targetUserId = msgBody.getSingleChatInfo().getUser2Id();
        if (StringUtils.isBlank(targetUserId)) {
            return false;
        }
        return userRelationCacheService.isFriend(currentUserId, targetUserId);
    }
}
