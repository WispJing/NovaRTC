package io.github.xiaotang.novartc.server.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 服务端给出整页顺序和可变状态，缺失的记录才附带正文。序号用字符串避免 JS 精度损失。
 */
public record ChatHistorySyncPage(String chatId, boolean hasMore, List<Entry> entries,
                                  @JsonInclude(JsonInclude.Include.NON_NULL) String prefixCount) {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Entry(String messageId, String chatSeq, boolean read, boolean delivered, boolean recalled,
                        boolean replyRecalled, ChatHistoryVO record) {
    }
}
