package com.delta.common.tenant;

/** Low cardinality: job is a code-defined name, never a tenant, token or event ID. */
@lombok.extern.slf4j.Slf4j
public record BackgroundJobOutcome(String job, String outcome) {
    public static void record(org.springframework.context.ApplicationEventPublisher events, String job, String outcome) {
        if (events == null) return; // Standalone callers without an application context have no meter registry.
        try { events.publishEvent(new BackgroundJobOutcome(job, outcome)); }
        catch (RuntimeException unavailable) { log.warn("background metric unavailable job={} outcome={}", job, outcome); }
    }
}
