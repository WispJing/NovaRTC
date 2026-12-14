package io.github.xiaotang.novartc.server.queue.rocketmq;

import io.github.xiaotang.novartc.common.util.JacksonUtil;
import io.github.xiaotang.novartc.server.config.IMConfigProperties;
import io.github.xiaotang.novartc.server.entity.common.TokenKickMessage;
import io.github.xiaotang.novartc.server.netty.LocalSessionDispatcher;
import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.github.xiaotang.novartc.server.queue.common.ChatDeliveryGuard;
import io.github.xiaotang.novartc.server.queue.common.InstanceIdProvider;
import io.github.xiaotang.novartc.server.queue.common.RocketMQHeader;
import jakarta.annotation.PreDestroy;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.remoting.protocol.heartbeat.MessageModel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Created on 2026/3/10 14:55
 *
 * @author tangj
 * @description
 */
@Configuration
public class RocketMQConsumerConfig {
    private final Logger logger = LoggerFactory.getLogger(RocketMQConsumerConfig.class);
    private final RocketMQHeader headers = new RocketMQHeader();

    @Value("${rocketmq.name-server}")
    private String nameServer;

    @Autowired
    private IMConfigProperties imConfigProperties;
    @Autowired
    private InstanceIdProvider instanceIdProvider;
    @Autowired
    private LocalSessionDispatcher localSessionDispatcher;
    @Autowired
    private ChatDeliveryGuard chatDeliveryGuard;
    @Autowired
    private io.github.xiaotang.novartc.server.service.GroupManagementService groups;

    private DefaultMQPushConsumer chatConsumer;
    private DefaultMQPushConsumer presenceConsumer;
    private DefaultMQPushConsumer tokenKickConsumer;

    @Bean
    public DefaultMQPushConsumer chatMessageConsumer() throws Exception {
        chatConsumer = new DefaultMQPushConsumer(imConfigProperties.getChatConsumerGroup());
        chatConsumer.setNamesrvAddr(nameServer);
        chatConsumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_LAST_OFFSET);
        // chatConsumer.setMessageModel(MessageModel.CLUSTERING);
        chatConsumer.setMessageModel(MessageModel.BROADCASTING);

        // 动态订阅：Tag 为当前实例 ID
        String instanceId = instanceIdProvider.getInstanceId();
        // 精确路由：只订阅本实例标签与兜底标签，Broker 侧过滤，避免全量广播
        chatConsumer.subscribe(imConfigProperties.getChatTopic(), instanceId + " || " + headers.getFallbackTag());
        logger.info("RocketMQ 会话消息消费者订阅完成: topic={}, group={}, tags={} || {}", imConfigProperties.getChatTopic(), imConfigProperties.getChatConsumerGroup(), instanceId, headers.getFallbackTag());

        chatConsumer.registerMessageListener((MessageListenerConcurrently) (msgList, context) -> {
            for (MessageExt msg : msgList) {
                try {
                    ChatMessage.MsgBody msgBody = ChatMessage.MsgBody.parseFrom(msg.getBody());
                    String msgId = msg.getProperty(headers.getMsgId());
                    String userStr = msg.getProperty(headers.getTargetUserId());
                    Set<String> targetUserId = Arrays.stream(userStr.split(",")).collect(Collectors.toSet());
                    targetUserId = targetUserId.stream().filter(localSessionDispatcher::isLocalChannel).collect(Collectors.toSet());
                    if (msgBody.getIsGroup()) {
                        if (!msgBody.hasGroupChatInfo()) continue;
                        targetUserId.retainAll(groups.activeMembers(msgBody.getGroupChatInfo().getGroupId(), msgBody.getGroupChatInfo().getChatId()));
                    }
                    for (String userId : targetUserId) {
                        if (chatDeliveryGuard.mayDeliver(msgBody)) {
                            localSessionDispatcher.sendToUser(userId, msgBody);
                        }
                    }
                } catch (Exception e) {
                    logger.error("RocketMQ 会话消息消费失败", e);
                    return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                }
            }
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });

        chatConsumer.start();
        logger.info("RocketMQ 会话消息消费者已启动");
        return chatConsumer;
    }

    @Bean
    public DefaultMQPushConsumer presenceBroadcastConsumer() throws Exception {
        presenceConsumer = new DefaultMQPushConsumer(imConfigProperties.getPresenceConsumerGroup());
        presenceConsumer.setNamesrvAddr(nameServer);
        presenceConsumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_LAST_OFFSET);
        presenceConsumer.setMessageModel(MessageModel.BROADCASTING);
        presenceConsumer.subscribe(imConfigProperties.getPresenceTopic(), "*");
        logger.info("RocketMQ 在线状态消费者订阅完成: topic={}, group={}", imConfigProperties.getPresenceTopic(), imConfigProperties.getPresenceConsumerGroup());

        presenceConsumer.registerMessageListener((MessageListenerConcurrently) (msgList, context) -> {
            for (MessageExt msg : msgList) {
                try {
                    String sourceInstanceId = msg.getProperty(headers.getSourceInstanceId());
                    if (instanceIdProvider.getInstanceId().equals(sourceInstanceId)) {
                        continue;
                    }
                    ChatMessage.MsgBody msgBody = ChatMessage.MsgBody.parseFrom(msg.getBody());
                    String targetUserStr = msg.getProperty(headers.getTargetUserId());
                    if (targetUserStr == null || targetUserStr.isBlank()) {
                        localSessionDispatcher.sendToAllUsers(msgBody);
                    } else {
                        Set<String> targetUserIds = Arrays.stream(targetUserStr.split(","))
                                .filter(userId -> userId != null && !userId.isBlank())
                                .filter(localSessionDispatcher::isLocalChannel)
                                .collect(Collectors.toSet());
                        localSessionDispatcher.sendToUsers(targetUserIds, msgBody);
                    }
                } catch (Exception e) {
                    logger.error("RocketMQ 在线状态事件消费失败", e);
                    return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                }
            }
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });

        presenceConsumer.start();
        logger.info("RocketMQ 在线状态消费者已启动");
        return presenceConsumer;
    }

    @Bean
    public DefaultMQPushConsumer tokenKickConsumer() throws Exception {
        tokenKickConsumer = new DefaultMQPushConsumer(imConfigProperties.getTokenKickConsumerGroup());
        tokenKickConsumer.setNamesrvAddr(nameServer);
        tokenKickConsumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_LAST_OFFSET);
        tokenKickConsumer.setMessageModel(MessageModel.BROADCASTING);
        tokenKickConsumer.subscribe(imConfigProperties.getTokenKickTopic(), "*");
        logger.info("RocketMQ 令牌踢下线消费者订阅完成: topic={}, group={}", imConfigProperties.getTokenKickTopic(), imConfigProperties.getTokenKickConsumerGroup());

        tokenKickConsumer.registerMessageListener((MessageListenerConcurrently) (msgList, context) -> {
            for (MessageExt msg : msgList) {
                try {
                    String sourceInstanceId = msg.getProperty(headers.getSourceInstanceId());
                    if (instanceIdProvider.getInstanceId().equals(sourceInstanceId)) {
                        continue;
                    }
                    TokenKickMessage kickMessage = JacksonUtil.toObject(new String(msg.getBody(), StandardCharsets.UTF_8), TokenKickMessage.class);
                    logger.info("收到令牌踢下线事件: userId={}", kickMessage.getUserId());
                    localSessionDispatcher.closeByToken(kickMessage.getToken());
                } catch (Exception e) {
                    logger.error("RocketMQ 令牌踢下线事件消费失败", e);
                    return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                }
            }
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });

        tokenKickConsumer.start();
        logger.info("RocketMQ 令牌踢下线消费者已启动");
        return tokenKickConsumer;
    }

    @PreDestroy
    public void destroy() {
        if (chatConsumer != null) {
            chatConsumer.shutdown();
            logger.info("RocketMQ 会话消息消费者已关闭");
        }
        if (presenceConsumer != null) {
            presenceConsumer.shutdown();
            logger.info("RocketMQ 在线状态消费者已关闭");
        }
        if (tokenKickConsumer != null) {
            tokenKickConsumer.shutdown();
            logger.info("RocketMQ 令牌踢下线消费者已关闭");
        }
    }
}
