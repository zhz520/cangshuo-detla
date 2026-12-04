package com.delta.admin.tenant;

import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantTaskDecorator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class TenantTaskDecoratorTest {
    @AfterEach
    void clearCurrentThread() {
        TenantContext.clear();
    }

    @Test
    void queuedContinuationMayRunOnSameWorkerAfterOriginalScopeCloses() throws Exception {
        var decorator = new TenantTaskDecorator();
        var pool = Executors.newSingleThreadExecutor();
        var result = new java.util.concurrent.CompletableFuture<String>();
        var workerAfter = new java.util.concurrent.CompletableFuture<String>();
        try {
            pool.submit(() -> TenantContext.runAs("tenant-a", () -> {
                var queued = decorator.decorate(() -> result.complete(TenantContext.requireId()));
                pool.execute(() -> {
                    try { queued.run(); }
                    catch (RuntimeException failure) { result.completeExceptionally(failure); }
                    finally { workerAfter.complete(TenantContext.currentIdOrNull()); }
                });
            })).get(5, TimeUnit.SECONDS);
            assertThat(result.get(5, TimeUnit.SECONDS)).isEqualTo("tenant-a");
            assertThat(workerAfter.get(5, TimeUnit.SECONDS)).isNull();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void stillBoundInlineCallerCannotCrossTenants() throws Exception {
        var decorator = new TenantTaskDecorator();
        var task = TenantContext.callAs("tenant-a", () -> decorator.decorate(
                () -> org.junit.jupiter.api.Assertions.fail("must not run in another scope")));
        TenantContext.runAs("tenant-b", () -> {
            org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, task::run);
            assertThat(TenantContext.requireId()).isEqualTo("tenant-b");
        });
    }

    @Test
    void asynchronousTaskReceivesTenantAndWorkerContextIsCleared() throws Exception {
        TenantTaskDecorator decorator = new TenantTaskDecorator();
        AtomicReference<String> first = new AtomicReference<>();
        AtomicReference<String> after = new AtomicReference<>();
        var pool = Executors.newSingleThreadExecutor();
        try {
            Runnable tenantA = TenantContext.callAs("tenant-a", () -> decorator.decorate(() -> first.set(TenantContext.currentIdOrNull())));
            pool.submit(tenantA).get(5, TimeUnit.SECONDS);
            pool.submit(() -> {
                after.set(TenantContext.currentIdOrNull());
            }).get(5, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(first).hasValue("tenant-a");
        assertThat(after.get()).isNull();
    }
}
