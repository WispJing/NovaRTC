package io.github.xiaotang.novartc.job.enums;

import lombok.Getter;

/** 任务通知发送状态。 */
@Getter
public enum JobSendStatus {
    FAIL(0), SUCCESS(1);

    private final Byte code;

    JobSendStatus(int code) {
        this.code = (byte) code;
    }
}
