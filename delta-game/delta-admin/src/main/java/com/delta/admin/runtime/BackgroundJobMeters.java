package com.delta.admin.runtime;

import com.delta.common.tenant.BackgroundJobOutcome;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class BackgroundJobMeters {
    private final MeterRegistry meters;
    @EventListener
    public void record(BackgroundJobOutcome event) {
        meters.counter("delta.background.jobs", "job", event.job(), "outcome", event.outcome()).increment();
    }
}
