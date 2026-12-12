package com.gymmate.shared.infrastructure.config;

import com.gymmate.shared.multitenancy.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskDecorator;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.UUID;
import java.util.concurrent.Executor;

@Configuration
@EnableAsync(proxyTargetClass = true) // class-based proxies: services implementing module APIs stay injectable by class
@Slf4j
public class AsyncConfig implements AsyncConfigurer {

    @Override
    public Executor getAsyncExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(5);
        executor.setMaxPoolSize(10);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("async-task-");
        executor.setTaskDecorator(tenantAwareTaskDecorator());
        executor.initialize();
        log.info("Async executor configured for background tasks");
        return executor;
    }

    private static TaskDecorator tenantAwareTaskDecorator() {
        return runnable -> {
            UUID tenantId = TenantContext.getCurrentTenantId();
            UUID gymId = TenantContext.getCurrentGymId();
            return () -> {
                try {
                    if (tenantId != null) {
                        TenantContext.setCurrentTenantId(tenantId);
                    }
                    if (gymId != null) {
                        TenantContext.setCurrentGymId(gymId);
                    }
                    runnable.run();
                } finally {
                    TenantContext.clear();
                }
            };
        };
    }
}
