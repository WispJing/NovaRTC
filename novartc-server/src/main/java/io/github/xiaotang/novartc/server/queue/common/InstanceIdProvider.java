package io.github.xiaotang.novartc.server.queue.common;

import jakarta.annotation.PostConstruct;
import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.UUID;

/**
 * MQ 路由标签和消费组共用同一个稳定、实例间唯一的标识。
 */
@Component
public class InstanceIdProvider {
    @Value("${rocketmq.enabled:false}")
    private boolean rocketMqEnabled;

    @Getter
    private String instanceId;

    @PostConstruct
    public void init() {
        instanceId = System.getenv("POD_NAME");
        if (instanceId != null && !instanceId.isBlank()) return;
        try {
            instanceId = InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException e) {
            // 随机组名无法继续消费上次进程的重试队列。
            if (rocketMqEnabled) throw new IllegalStateException("无法获取稳定的 MQ 实例标识，请配置 POD_NAME", e);
            instanceId = UUID.randomUUID().toString();
        }
    }
}
