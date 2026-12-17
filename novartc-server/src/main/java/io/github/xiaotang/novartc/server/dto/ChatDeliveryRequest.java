package io.github.xiaotang.novartc.server.dto;

import java.util.List;

/** 仅确认本端已保存的单聊消息；用户及会话设备由服务端从认证上下文确定。 */
public record ChatDeliveryRequest(String chatId, List<String> messageIds) {
}
