package io.github.xiaotang.novartc.server.dto;

import java.util.List;

/**
 * 同一会话内待核对的客户端消息标识，不接受客户端指定发送者。
 */
public record ChatMessageStatusRequest(String chatId, List<String> clientMessageIds) {
}
