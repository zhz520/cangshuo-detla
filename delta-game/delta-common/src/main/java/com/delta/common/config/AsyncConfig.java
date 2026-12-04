package com.delta.common.config;

import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.slf4j.LoggerFactory;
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
        var log = LoggerFactory.getLogger(AsyncConfig.class);
        return (error, method, arguments) -> {
            String job = method.getDeclaringClass().getSimpleName() + "." + method.getName();
            try {
                BackgroundJobOutcome.record(outcomes, job, "async_failed");
            } finally {
                // 异常消息和异步参数可能携带订单、手机号或外部请求详情。
                log.error("异步任务失败 job={} failureType={}", job, error.getClass().getName());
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
