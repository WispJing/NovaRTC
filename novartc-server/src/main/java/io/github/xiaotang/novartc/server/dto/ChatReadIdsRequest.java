package io.github.xiaotang.novartc.server.dto;

import lombok.Data;

import java.util.List;

@Data
public class ChatReadIdsRequest {
    private String chatId;
    private List<String> messageIds;
}
