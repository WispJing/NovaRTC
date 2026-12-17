package io.github.xiaotang.novartc.server.dto;

import java.util.List;

/** 仅确认本端已保存的单聊消息；用户及会话设备由服务端从认证上下文确定。 */
public record ChatDeliveryRequest(String chatId, List<String> messageIds) {
    public static final int MAX_BATCH_SIZE = 100;
    public static final int MAX_ID_LENGTH = 128;
    public static final String INVALID_REQUEST = "会话或送达消息标识无效（每批最多" + MAX_BATCH_SIZE + "条）";
}
