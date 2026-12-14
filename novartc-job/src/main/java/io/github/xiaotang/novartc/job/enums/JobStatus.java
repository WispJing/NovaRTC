package io.github.xiaotang.novartc.job.enums;

import lombok.Getter;

/** 任务启停状态。 */
@Getter
public enum JobStatus {
    DISABLED(0), ENABLED(1);

    private final Byte code;

    JobStatus(int code) {
        this.code = (byte) code;
    }
}
