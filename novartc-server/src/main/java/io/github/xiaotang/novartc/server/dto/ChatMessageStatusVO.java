package io.github.xiaotang.novartc.server.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 仅报告持久化结果，不表示接收方已送达或已读。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ChatMessageStatusVO(String clientMessageId, Status status, String messageId, Long chatSeq) {
    public enum Status {SENT, RECALLED, NOT_FOUND}
}
