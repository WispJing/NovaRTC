package io.github.xiaotang.novartc.server.queue.rocketmq;

import io.github.xiaotang.novartc.server.config.IMConfigProperties;
import io.github.xiaotang.novartc.server.netty.LocalSessionDispatcher;
import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.github.xiaotang.novartc.server.proto.ChatProtocol;
import io.github.xiaotang.novartc.server.queue.ChatDispatchService;
import io.github.xiaotang.novartc.server.queue.common.ChatDeliveryGuard;
import io.github.xiaotang.novartc.server.queue.common.InstanceIdProvider;
import io.github.xiaotang.novartc.server.queue.common.RocketMQHeader;
import io.github.xiaotang.novartc.server.queue.common.UserRouteService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * RocketMQ 会话消息分发服务（多实例模式）。
 * <p>
 * 按目标用户所在实例精确路由：以实例 ID 作为消息 Tag，Broker 侧完成过滤，
 * 各实例只拉取发给自己的消息，避免全量广播放大；路由表未命中的用户
 * 走兜底标签，所有实例接收后按本地连接过滤投递。
 */
@Service
@ConditionalOnProperty(prefix = "rocketmq", name = "enabled", havingValue = "true")
@RequiredArgsConstructor
public class RocketMQChatDispatchService implements ChatDispatchService {
    private final Logger logger = LoggerFactory.getLogger(RocketMQChatDispatchService.class);
    private final RocketMQHeader headers = new RocketMQHeader();
    private final RocketMQTemplate rocketMQTemplate;
    private final UserRouteService userRouteService;
    private final LocalSessionDispatcher localSessionDispatcher;
    private final ChatDeliveryGuard chatDeliveryGuard;
    private final InstanceIdProvider instanceIdProvider;
    private final IMConfigProperties iMConfigProperties;

    @Override
    public void dispatch(ChatMessage.MsgBody message) {
        // 同一账号可在本机和远端同时在线。瞬时状态只投在线实例，离线靠重连快照恢复，
        // 不为每个离线群成员向全体实例发送 fallback 广播。
        boolean social = message.getMessageType() == ChatMessage.MessageType.SOCIAL_EVENT;
        if (social || message.getMessageType() == ChatMessage.MessageType.DELIVERY_ACK
                || (message.getMessageType() == ChatMessage.MessageType.SYSTEM
                && message.getMessageId().startsWith(ChatProtocol.REALTIME_ID_PREFIX))) {
            String userId = message.getSingleChatInfo().getUser2Id();
            if (social && !chatDeliveryGuard.visibleTargets(message).contains(userId)) return;
            localSessionDispatcher.sendToUser(userId, message);
            for (String instance : userRouteService.getUserInstances(userId)) {
                if (!instance.equals(instanceIdProvider.getInstanceId())) {
                    sendToInstance(instance, message, Set.of(userId));
                }
            }
            return;
        }
        Set<String> targets = chatDeliveryGuard.visibleTargets(message);
        Set<String> local = targets.stream().filter(localSessionDispatcher::isLocalChannel).collect(Collectors.toSet());
        chatDeliveryGuard.deliverLocal(message, local);

        // 正文和撤回须覆盖同一账号在其他实例上的连接。
        Set<String> routed = new HashSet<>(targets);
        if (!ChatDeliveryGuard.isBody(message) && message.getMessageType() != ChatMessage.MessageType.RECALL) {
            routed.removeAll(local);
        }
        Map<String, Set<String>> routes = groupTargetsByInstance(routed, local);
        if (routes.isEmpty()) return;
        // 路由查询和本地写入可能耗时，交给 Broker 前再次收窄可见范围。
        Set<String> allowed = ChatDeliveryGuard.isBody(message) ? chatDeliveryGuard.visibleTargets(message) : targets;
        routes.forEach((tag, users) -> {
            users.retainAll(allowed);
            if (!users.isEmpty()) sendToInstance(tag, message, users);
        });
    }

    /**
     * 按目标实例对用户分组。
     * <p>
     * 路由表为空（或只剩本地实例的过期路由）的用户归入兜底标签组，
     * 由各实例消费后按本地连接过滤。已本地直投且无其他路由时无需广播。
     *
     * @param userIds 需要查询远端路由的目标用户集合
     * @param local   已在本实例投递的用户
     * @return 实例 ID（或 fallback 标签）到用户集合的映射
     */
    private Map<String, Set<String>> groupTargetsByInstance(Set<String> userIds, Set<String> local) {
        String localInstance = instanceIdProvider.getInstanceId();
        Map<String, Set<String>> instanceToUsers = new HashMap<>();
        for (String userId : userIds) {
            Set<String> instances = userRouteService.getUserInstances(userId);
            Set<String> remoteInstances = instances == null ? Set.of()
                    : instances.stream()
                    .filter(StringUtils::isNotBlank)
                    .filter(instanceId -> !StringUtils.equals(instanceId, localInstance))
                    .collect(Collectors.toSet());
            if (remoteInstances.isEmpty() && !local.contains(userId)) {
                instanceToUsers.computeIfAbsent(headers.getFallbackTag(), key -> new HashSet<>()).add(userId);
                continue;
            }
            for (String instanceId : remoteInstances) {
                instanceToUsers.computeIfAbsent(instanceId, key -> new HashSet<>()).add(userId);
            }
        }
        return instanceToUsers;
    }

    private void sendToInstance(String tag, ChatMessage.MsgBody message, Set<String> userIds) {
        try {
            SendResult sendResult = rocketMQTemplate.syncSendOrderly(
                    iMConfigProperties.getChatTopic() + ":" + tag,
                    MessageBuilder
                            .withPayload(message.toByteArray())
                            .setHeader(headers.getMsgId(), message.getMessageId())
                            .setHeader(headers.getTargetUserId(), String.join(",", userIds))
                            .build(),
                    message.getSender().getUserId()
            );
            if (sendResult == null || sendResult.getSendStatus() != SendStatus.SEND_OK) {
                throw new IllegalStateException("RocketMQ 未确认接收: " + (sendResult == null ? null : sendResult.getSendStatus()));
            }
        } catch (RuntimeException e) {
            // 朋友圈事件由上游 MQ 消费者重试，Broker 未确认时不能吞掉异常。
            if (ChatDeliveryGuard.isBody(message) || message.getMessageType() == ChatMessage.MessageType.SOCIAL_EVENT)
                throw e;
            logger.error("RocketMQ 通知投递失败: tag={}, messageId={}", tag, message.getMessageId(), e);
        }
    }
}
