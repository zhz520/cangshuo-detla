package com.delta.common.tenant;

import com.delta.common.observability.LogContext;
import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/** Executes a scheduled unit once in legacy mode or once per active tenant in shared mode. */
@Slf4j
public final class TenantScheduler {
    private static final ConcurrentHashMap<String, ReentrantLock> JOB_LOCKS = new ConcurrentHashMap<>();

    private TenantScheduler() {
    }

    /**
     * Runs one named job at most once in this process. Per-tenant execution and
     * context cleanup remain identical to {@link #forEachScope(TenantRegistry, TenantTask)}.
     */
    public static void runLocal(String jobId, TenantRegistry registry, TenantTask task) {
        if (jobId == null || jobId.isBlank()) throw new IllegalArgumentException("jobId is required");
        try (var diagnostics = LogContext.scheduled().open()) {
            ReentrantLock lock = JOB_LOCKS.computeIfAbsent(jobId, ignored -> new ReentrantLock());
            if (!lock.tryLock()) {
                log.warn("定时任务[{}]仍在执行，跳过本轮重叠调度", jobId);
                return;
            }
            long started = System.nanoTime();
            try {
                runForTenants(registry, task);
                log.info("定时任务[{}]完成，耗时{}ms", jobId, (System.nanoTime() - started) / 1_000_000);
            } finally {
                lock.unlock();
            }
        }
    }

    /** A node resource, not one job per tenant or per cluster (e.g. the live socket table). */
    public static void runSystem(String job, org.springframework.context.ApplicationEventPublisher events, Runnable action) {
        if (TenantContext.currentIdOrNull() != null) throw new IllegalStateException("system tick inside tenant scope");
        try (var diagnostics = LogContext.scheduled().open()) {
            action.run();
        } catch (RuntimeException | Error failure) {
            BackgroundJobOutcome.record(events, job, "node_failed");
            throw failure;
        } finally {
            TenantContext.clear();
        }
    }

    public static void forEachScope(TenantRegistry registry, TenantTask task) {
        try (var diagnostics = LogContext.scheduled().open()) {
            runForTenants(registry, task);
        }
    }

    /** 从无租户上下文开始，逐个执行启用租户的任务，退出作用域后再进入下一租户。 */
    private static void runForTenants(TenantRegistry registry, TenantTask task) {
        if (TenantContext.currentIdOrNull() != null) throw new IllegalStateException("scheduled fan-out requires a clean tenant context");
        if (registry == null || !registry.isSharedEnabled()) {
            try { runTask(task); } finally { TenantContext.clear(); }
            return;
        }
        for (TenantDefinition tenant : registry.activeTenants()) {
            if (Thread.currentThread().isInterrupted()) return;
            try (var scope = TenantContext.open(tenant.id()); var diagnostics = LogContext.scheduled().open()) {
                runTask(task);
            } catch (Exception error) {
                log.error("无法进入租户[{}]的定时任务上下文: {}", tenant.id(), error.getClass().getSimpleName());
            }
        }
    }

    private static void runTask(TenantTask task) {
        try {
            task.run();
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
            log.warn("定时任务中断");
        } catch (Exception error) {
            // Log while the failing tenant's scope is still active.
            log.error("定时任务执行失败", error);
        }
    }

    @FunctionalInterface
    public interface TenantTask {
        void run() throws Exception;
    }
}
