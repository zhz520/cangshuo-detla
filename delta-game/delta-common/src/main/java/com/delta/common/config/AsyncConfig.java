package com.delta.common.config;

import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.aop.interceptor.SimpleAsyncUncaughtExceptionHandler;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import com.delta.common.tenant.BackgroundJobOutcome;

import com.delta.common.observability.LogContext;
import org.springframework.boot.task.ThreadPoolTaskSchedulerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import com.delta.common.tenant.TenantTaskDecorator;
import java.util.concurrent.Executor;

@Configuration
@EnableAsync
public class AsyncConfig implements AsyncConfigurer {
    @org.springframework.beans.factory.annotation.Autowired private ApplicationEventPublisher outcomes;

    @Override
    public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
        var delegate = new SimpleAsyncUncaughtExceptionHandler();
        return (error, method, arguments) -> {
            try {
                BackgroundJobOutcome.record(outcomes, method.getDeclaringClass().getSimpleName() + "." + method.getName(), "async_failed");
            } finally {
                delegate.handleUncaughtException(error, method, arguments);
            }
        };
    }

    /** A periodic Runnable is registered once; create a fresh trace each time it actually runs. */
    @Bean
    public ThreadPoolTaskSchedulerCustomizer scheduledLogContext() {
        return scheduler -> scheduler.setTaskDecorator(task -> () -> {
            try (var diagnostics = LogContext.scheduled().open()) { task.run(); }
        });
    }

    @Bean({"taskExecutor", "asyncExecutor"})
    public Executor asyncExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(5);
        executor.setMaxPoolSize(20);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("delta-async-");
        executor.setTaskDecorator(new TenantTaskDecorator());
        executor.setRejectedExecutionHandler((task, pool) -> {
            if (pool.isShutdown()) {
                BackgroundJobOutcome.record(outcomes, "async-submit", "rejected");
                throw new java.util.concurrent.RejectedExecutionException("async executor stopped");
            }
            task.run();
        });
        executor.initialize();
        return executor;
    }
}
