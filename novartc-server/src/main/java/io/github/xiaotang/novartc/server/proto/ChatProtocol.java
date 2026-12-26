package io.github.xiaotang.novartc.server.proto;

import io.github.xiaotang.novartc.server.proto.ChatMessage.MessageType;

import java.util.List;
import java.util.Set;

/**
 * Protobuf 之外的聊天协议约定。正文类型以生成的枚举为准，持久化使用枚举名。
 */
public final class ChatProtocol {
    private ChatProtocol() {
    }

    public static final String REALTIME_ID_PREFIX = "realtime:v1:";
    public static final String DELIVERY_ID_PREFIX = "delivery:v1:";
    public static final String DELIVERY_ACK_SERVER_ONLY = "送达回执帧仅限服务端下发";

    public static final Set<MessageType> BODY_TYPES = Set.of(MessageType.TEXT, MessageType.IMAGE,
            MessageType.TEXT_AND_IMAGE, MessageType.FILE, MessageType.VIDEO, MessageType.AUDIO);
    public static final List<String> BODY_TYPE_NAMES = BODY_TYPES.stream().map(MessageType::name).toList();
}
