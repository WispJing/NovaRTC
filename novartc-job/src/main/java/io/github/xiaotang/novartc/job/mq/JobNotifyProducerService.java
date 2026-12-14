package io.github.xiaotang.novartc.job.mq;

import io.github.xiaotang.novartc.common.job.JobInvokeMessage;
import io.github.xiaotang.novartc.common.util.JacksonUtil;
import io.github.xiaotang.novartc.job.config.JobMqProperties;
import lombok.RequiredArgsConstructor;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.messaging.support.MessageBuilder;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * 定时任务执行通知消息生产者：调度平台 -> NovaRTC 服务。
 *
 * @author xiaotang
 */
@Service
@RequiredArgsConstructor
public class JobNotifyProducerService {

    private final String logIdHeader = "JOB_LOG_ID";

    private final RocketMQTemplate rocketMQTemplate;
    private final JobMqProperties jobMqProperties;

    /**
     * 同步发送任务执行通知消息。
     */
    public SendResult send(JobInvokeMessage message) {
        if (StringUtils.isBlank(message.getTargetService())) {
            throw new IllegalArgumentException("目标服务不能为空，拒绝发送任务消息");
        }
        return rocketMQTemplate.syncSend(
                jobMqProperties.getTopic() + ":" + message.getTargetService(),
                MessageBuilder.withPayload(JacksonUtil.toJson(message))
                        .setHeader(logIdHeader, message.getLogId())
                        .build(),
                jobMqProperties.getSendTimeoutMs()
        );
    }
}
