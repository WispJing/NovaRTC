package io.github.xiaotang.novartc.server.dto;

import lombok.Data;

/**
 * Created on 2026/3/24 11:58
 *
 * @author tangj
 * @description
 */
@Data
public class ChatReadRequest {
    private String chatId;
    // 缺省时保留旧客户端“整个会话已读”的语义。
    private String throughMessageId;
}
