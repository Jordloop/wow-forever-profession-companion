package com.wowcompanion.synchronization;

import java.time.Clock;
import java.util.concurrent.ThreadPoolExecutor;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class SyncInfrastructureConfiguration {
    @Bean
    Clock synchronizationClock() {
        return Clock.systemUTC();
    }

    @Bean(name = "syncWorkerExecutor")
    ThreadPoolTaskExecutor syncWorkerExecutor(
            @Value("${app.synchronization.worker-count:3}") int workerCount) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(workerCount);
        executor.setMaxPoolSize(workerCount);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("sync-worker-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(false);
        return executor;
    }
}
