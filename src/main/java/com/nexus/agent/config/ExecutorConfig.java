package com.nexus.agent.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

/**
 * Agent 执行线程池 —— Run 与并行任务的调度底座。
 * (生产演进: JDK 21 可切换虚拟线程, 池化模型与调用方无耦合。)
 */
@Configuration
public class ExecutorConfig {

    @Bean(name = "agentExecutor")
    public Executor agentExecutor(NexusProperties props) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(props.getRuntime().getExecutorPoolSize());
        executor.setMaxPoolSize(props.getRuntime().getExecutorPoolSize() * 2);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("nexus-agent-");
        executor.initialize();
        return executor;
    }
}
