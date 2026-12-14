package io.github.xiaotang.novartc.job.enums;

import lombok.Getter;

/** 任务并发策略。 */
@Getter
public enum JobConcurrency {
    SERIAL(0), CONCURRENT(1);

    private final Byte code;

    JobConcurrency(int code) {
        this.code = (byte) code;
    }
}
