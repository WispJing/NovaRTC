package io.github.xiaotang.novartc.server.service;

import io.github.xiaotang.novartc.server.proto.ChatMessage;

/**
 * 消息持久化服务，负责写入消息存储并补全服务端元数据。
 */
public interface MessagePersistenceService {
    /**
     * 持久化消息并返回补全后的消息体。
     */
    record PersistResult(ChatMessage.MsgBody message, boolean created) {
    }

    ChatMessage.MsgBody persist(ChatMessage.MsgBody message, String authenticatedUserId);

    PersistResult persistOnce(ChatMessage.MsgBody message, String authenticatedUserId);

    /**
     * 仅服务端 Hermes 出站入口使用，稳定 ID 同时作为 Mongo _id，重试不新建消息。
     */
    ChatMessage.MsgBody persistHermes(ChatMessage.MsgBody message, String botId, String stableMessageId);
}
