package com.delta.common.tenant;

import com.delta.common.observability.LogContext;
import org.springframework.core.task.TaskDecorator;

/** Carries the trusted tenant boundary into an asynchronous task, then clears it. */
public class TenantTaskDecorator implements TaskDecorator {
    @Override
    public Runnable decorate(Runnable task) {
        String tenantId = TenantContext.currentIdOrNull();
        LogContext context = LogContext.capture();
        Thread submitter = Thread.currentThread();
        return () -> {
            // A worker may dequeue a task it submitted after unwinding its original tenant scope.
            // Only a still-bound submitting thread can be executing inside that caller's scope.
            String boundTenant = TenantContext.currentIdOrNull();
            boolean inline = Thread.currentThread() == submitter && boundTenant != null;
            if (inline && !java.util.Objects.equals(tenantId, boundTenant))
                throw new IllegalStateException("inline async task crossed tenant scopes");
            if (!inline) TenantContext.clear();
            try (var tenant = tenantId == null ? null : TenantContext.open(tenantId);
                 var diagnostics = context.open()) {
                task.run();
            } finally {
                if (!inline) TenantContext.clear();
            }
        };
    }
}
