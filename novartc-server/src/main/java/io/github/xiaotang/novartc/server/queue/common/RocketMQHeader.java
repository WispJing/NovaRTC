package io.github.xiaotang.novartc.server.queue.common;

import lombok.Getter;

/**
 * RocketMQ 生产者和消费者共用的消息头名称及路由标签。
 */
@Getter
public final class RocketMQHeader {
    private final String msgId = "msgId";
    private final String targetUserId = "targetUserId";
    private final String sourceInstanceId = "sourceInstanceId";
    /**
     * 路由表未命中时的兜底消息标签：所有实例均订阅该标签，收到后按本地连接过滤投递。
     */
    private final String fallbackTag = "novartc-fallback";
}
