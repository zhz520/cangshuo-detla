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
            boolean inline = Thread.currentThread() == submitter;
            if (inline && !java.util.Objects.equals(tenantId, TenantContext.currentIdOrNull()))
                throw new IllegalStateException("inline async task crossed tenant scopes");
            if (!inline) TenantContext.clear();
            try (var tenant = tenantId == null ? null : TenantContext.open(tenantId);
                 var diagnostics = context.open()) {
                task.run();
            } finally {
                if (!inline || tenantId == null) TenantContext.clear();
            }
        };
    }
}
