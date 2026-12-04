package com.delta.common.tenant;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/** A lease covers the actual synchronous callback, not just submission to its worker. */
@Component
@Slf4j
public class LeasedTenantJobs implements AutoCloseable {
    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
    private static final ThreadLocal<Owner> CURRENT = new ThreadLocal<>();
    private final TenantRegistry tenants;
    private final ScheduleLeaseStore store;
    private final ApplicationEventPublisher events;
    private final String namespace;
    private final Duration ttl;
    private final Object lifecycle = new Object();
    private volatile boolean closing;
    private int active;
    private final long maxRunNanos;
    private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(2, r -> {
        var thread = new Thread(r, "delta-lease-renewal");
        thread.setDaemon(true);
        return thread;
    });

    public LeasedTenantJobs(TenantRegistry tenants, ScheduleLeaseStore store, ApplicationEventPublisher events,
            @Value("${delta.scheduler.namespace:default}") String namespace,
            @Value("${delta.scheduler.lease-ms:30000}") long millis,
            @Value("${delta.scheduler.max-run-ms:900000}") long maxRunMillis) {
        this.tenants = Objects.requireNonNull(tenants);
        this.store = Objects.requireNonNull(store);
        this.events = Objects.requireNonNull(events);
        this.namespace = name(namespace);
        if (millis < 300 || millis > 120_000) throw new IllegalArgumentException("invalid scheduler lease duration");
        if (maxRunMillis < millis || maxRunMillis > 86_400_000L) throw new IllegalArgumentException("invalid scheduler run budget");
        maxRunNanos = TimeUnit.MILLISECONDS.toNanos(maxRunMillis);
        ttl = Duration.ofMillis(millis);
        timer.setRemoveOnCancelPolicy(true);
    }

    private static String name(String value) {
        if (value == null || !NAME.matcher(value).matches()) throw new IllegalArgumentException("invalid scheduler key");
        return value;
    }

    /** 按部署命名空间、租户和任务名竞争租约，不让不同租户共用同一把调度锁。 */
    public void run(String job, TenantScheduler.TenantTask task) {
        name(job);
        if (TenantContext.currentIdOrNull() != null || CURRENT.get() != null)
            throw new IllegalStateException("periodic fan-out inside another scope");
        TenantScheduler.forEachScope(tenants, () -> {
            String scope = tenants.isSharedEnabled() ? "tenant:" + TenantContext.requireId() : "single";
            once(job, "delta:schedule:" + namespace + ":" + scope + ":" + job, task);
        });
    }

    /** Between independent units only; never interrupt or split an in-flight transaction. */
    public static void checkpoint() {
        var owner = CURRENT.get();
        if (owner != null) owner.check();
    }

    /** Existing per-item recovery paths continue processing (no replay of already sent events). */
    public static void itemFailed() {
        var owner = CURRENT.get();
        if (owner != null && !owner.partial) {
            owner.partial = true;
            owner.emit("partial_failure");
        }
    }

    private void once(String job, String key, TenantScheduler.TenantTask task) throws Exception {
        synchronized (lifecycle) {
            if (!closing) active++;
            else { outcome(job, "stopping"); return; }
        }
        try { runOwned(job, key, task); }
        finally {
            synchronized (lifecycle) {
                if (--active == 0 && closing) timer.shutdown();
            }
        }
    }

    private void runOwned(String job, String key, TenantScheduler.TenantTask task) throws Exception {
        var owner = new Owner(job, key);
        final boolean acquired;
        try { acquired = store.acquire(key, owner.token, ttl); }
        catch (RuntimeException unavailable) { outcome(job, "acquire_error"); throw unavailable; }
        if (!acquired) { outcome(job, "busy"); return; }
        java.util.concurrent.ScheduledFuture<?> heartbeat = null;
        try {
            owner.check();
            long interval = ttl.toMillis() / 3;
            heartbeat = timer.scheduleWithFixedDelay(owner::renew, interval, interval, TimeUnit.MILLISECONDS);
            CURRENT.set(owner);
            owner.check();
            task.run();
            owner.check();
            owner.finished = true;
        } catch (Exception | Error failure) {
            outcome(job, "failed");
            throw failure;
        } finally {
            owner.stopped = true;
            CURRENT.remove();
            if (heartbeat != null) heartbeat.cancel(false);
            // A concurrent renewal can only extend this very token; never recreate a released lease.
            try {
                if (!store.release(key, owner.token)) owner.lost();
                else if (owner.finished && !owner.partial && !owner.lost.get()) outcome(job, "completed");
            } catch (RuntimeException unavailable) {
                outcome(job, "release_error");
                log.warn("schedule release unavailable job={}; relying on TTL", job);
            }
        }
    }

    private final class Owner {
        final String job, key, token = UUID.randomUUID().toString();
        final AtomicBoolean lost = new AtomicBoolean();
        volatile long deadline = System.nanoTime() + ttl.toNanos();
        final long stopStarting = System.nanoTime() + maxRunNanos;
        final AtomicBoolean overBudget = new AtomicBoolean();
        boolean partial, finished;
        volatile boolean stopped;
        Owner(String job, String key) { this.job = job; this.key = key; }
        void emit(String state) { outcome(job, state); }
        void lost() {
            if (lost.compareAndSet(false, true)) {
                emit("lease_lost");
                log.warn("schedule ownership uncertain job={}; stopping at unit boundary", job);
            }
        }
        boolean timedOut() {
            if (System.nanoTime() - stopStarting < 0) return false;
            if (overBudget.compareAndSet(false, true)) emit("budget_exhausted");
            return true;
        }
        void check() {
            if (System.nanoTime() - deadline >= 0) lost();
            if (lost.get()) throw new IllegalStateException("schedule ownership lost: " + job);
            if (timedOut()) throw new IllegalStateException("schedule time budget exhausted: " + job);
            if (closing) throw new IllegalStateException("scheduler stopping: " + job);
        }
        void renew() {
            long start = System.nanoTime();
            if (stopped || lost.get()) return;
            // Signal an overrun, but keep ownership until the active unit returns. Never kill a transaction.
            timedOut();
            if (start - deadline >= 0) { lost(); return; }
            try {
                boolean renewed = store.renew(key, token, ttl);
                if (stopped) return;
                if (!renewed || System.nanoTime() - deadline >= 0) lost();
                else deadline = start + ttl.toNanos();
            } catch (RuntimeException unavailable) { if (!stopped) lost(); }
        }
    }

    private void outcome(String job, String state) {
        BackgroundJobOutcome.record(events, job, state);
    }

    @Override @PreDestroy public void close() {
        synchronized (lifecycle) {
            closing = true;
            // Do not unprotect an in-flight write or send just because the application is draining.
            if (active == 0) timer.shutdown();
        }
    }
}
