package com.spdb.messageparse;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class ParseExecutionConfig {
    @Bean("messageParseTaskExecutor")
    ThreadPoolTaskExecutor messageParseTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(8);
        executor.setThreadNamePrefix("message-parse-task-");
        executor.initialize();
        return executor;
    }

    @Bean("messageParseBucketExecutor")
    ThreadPoolTaskExecutor messageParseBucketExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(64);
        executor.setMaxPoolSize(64);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("message-parse-bucket-");
        executor.initialize();
        return executor;
    }
}
