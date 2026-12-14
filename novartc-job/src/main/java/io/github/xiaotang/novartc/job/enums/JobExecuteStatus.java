package io.github.xiaotang.novartc.job.enums;

import lombok.Getter;

/** 调度日志执行状态，编码对应 job_log.execute_status。 */
@Getter
public enum JobExecuteStatus {
    PENDING(0), SUCCESS(1), FAIL(2), PROCESSING(3);

    private final Byte code;

    JobExecuteStatus(int code) {
        this.code = (byte) code;
    }
}
