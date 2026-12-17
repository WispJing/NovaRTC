package io.github.xiaotang.novartc.server.netty;

import io.netty.util.AttributeKey;

/**
 * Created on 2026/3/5 14:03
 *
 * @author tangj
 * @description
 */
public class NettyAttributes {
    // 用户ID
    public static final AttributeKey<String> USER_ID = AttributeKey.valueOf("userId");
    public static final AttributeKey<String> TOKEN = AttributeKey.valueOf("token");
    public static final AttributeKey<Boolean> DELIVERY_ACK_SUPPORTED = AttributeKey.valueOf("deliveryAckSupported");

    // 用户名
    public static final AttributeKey<String> USERNAME = AttributeKey.valueOf("username");

    public static final AttributeKey<Integer> HEARTBEAT_COUNT = AttributeKey.valueOf("heartbeatCount");
}
