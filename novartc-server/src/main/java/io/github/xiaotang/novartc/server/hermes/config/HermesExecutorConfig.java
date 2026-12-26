package io.github.xiaotang.novartc.server.hermes.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

/**
 * 独立有界线程池，饱和时拒绝，不把供应商调用回退到 IM 线程。
 */
@Configuration(proxyBeanMethods = false)
public class HermesExecutorConfig {
    @Bean("hermesExecutor")
    public ThreadPoolTaskExecutor hermesExecutor(HermesProperties properties) {
        HermesProperties.Runtime runtime = properties.getRuntime();
        return executor("hermes-", runtime.getCorePoolSize(), runtime.getMaxPoolSize(), runtime.getQueueCapacity());
    }

    @Bean("hermesMemoryExecutor")
    public ThreadPoolTaskExecutor hermesMemoryExecutor(HermesProperties properties) {
        HermesProperties.Runtime runtime = properties.getRuntime();
        return executor("hermes-memory-", runtime.getMemoryPoolSize(), runtime.getMemoryPoolSize(),
                runtime.getMemoryQueueCapacity());
    }

    private ThreadPoolTaskExecutor executor(String prefix, int core, int max, int capacity) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix(prefix);
        executor.setCorePoolSize(core);
        executor.setMaxPoolSize(max);
        executor.setQueueCapacity(capacity);
        executor.setKeepAliveSeconds(30);
        executor.setAllowCoreThreadTimeOut(true);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(false);
        executor.setAwaitTerminationSeconds(5);
        return executor;
    }
}
