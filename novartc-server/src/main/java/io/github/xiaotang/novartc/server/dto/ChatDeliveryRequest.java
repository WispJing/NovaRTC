package io.github.xiaotang.novartc.server.dto;

import java.util.List;
import java.util.regex.Pattern;

/**
 * deviceId 仅标识本地收件分区，不能作为身份凭证；旧客户端可省略。
 */
public record ChatDeliveryRequest(String chatId, List<String> messageIds, String deviceId) {
    public static final Pattern DEVICE_ID = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
    public static final int MAX_BATCH_SIZE = 100;
    public static final int MAX_ID_LENGTH = 128;
    public static final String INVALID_REQUEST = "会话或送达消息标识无效（每批最多" + MAX_BATCH_SIZE + "条）";
}
