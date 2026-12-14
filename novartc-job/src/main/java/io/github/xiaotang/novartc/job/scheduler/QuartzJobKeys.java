package io.github.xiaotang.novartc.job.scheduler;

import lombok.Getter;
import org.springframework.stereotype.Component;

/** 注册和读取 Quartz 任务时共用的分组和数据键。 */
@Getter
@Component
public class QuartzJobKeys {
    private final String group = "novartc-job";
    private final String jobIdKey = "jobId";
}
