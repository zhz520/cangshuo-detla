package com.delta.common.observability;

import com.delta.common.tenant.TenantContext;
import org.slf4j.MDC;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Correlation only, never authority. MDC is an output, not a source for the next task. */
public final class LogContext {
    private static final ThreadLocal<LogContext> CURRENT = new ThreadLocal<>();
    private static final Set<String> ROLES = Set.of("ADMIN", "CS", "PLAYER", "USER", "GUEST");
    private final String traceId;
    private final String role;

    private LogContext(String traceId, String role) {
        this.traceId = traceId;
        this.role = role;
    }

    public static LogContext request() {
        return fresh("ANONYMOUS");
    }

    public static LogContext scheduled() {
        return fresh("SYSTEM");
    }

    private static LogContext fresh(String role) {
        return new LogContext(UUID.randomUUID().toString().replace("-", ""), role);
    }

    public static LogContext capture() {
        LogContext current = CURRENT.get();
        return current == null ? request() : current;
    }

    public String traceId() {
        return traceId;
    }

    /** Only pass a server-verified principal, never claims, headers or a message body. */
    public LogContext withPrincipal(Map<String, ?> verified) {
        Object type = verified == null ? null : verified.get("userType");
        return new LogContext(traceId, type instanceof String s && ROLES.contains(s) ? s : "ANONYMOUS");
    }

    public Scope open() {
        LogContext previous = CURRENT.get();
        Map<String, String> previousMdc = MDC.getCopyOfContextMap();
        String tenant = TenantContext.currentIdOrNull();
        MDC.setContextMap(Map.of("traceId", traceId, "tenantId", tenant == null ? "-" : tenant, "role", role));
        CURRENT.set(this);
        return () -> {
            if (previous == null) CURRENT.remove(); else CURRENT.set(previous);
            if (previousMdc == null) MDC.clear(); else MDC.setContextMap(previousMdc);
        };
    }

    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override void close();
    }
}
