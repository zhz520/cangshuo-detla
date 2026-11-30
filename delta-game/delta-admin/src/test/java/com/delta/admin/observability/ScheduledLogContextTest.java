package com.delta.admin.observability;

import com.delta.common.config.AsyncConfig;
import com.delta.common.tenant.TenantTaskDecorator;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class ScheduledLogContextTest {
    @Test
    void periodicWorkGetsANewSystemTracePerTickNotPerRegistration() throws Exception {
        var scheduler = new ThreadPoolTaskScheduler();
        new AsyncConfig().scheduledLogContext().customize(scheduler);
        scheduler.initialize();
        var observed = new LinkedBlockingQueue<Map<String, String>>();
        try {
            var repeated = scheduler.scheduleWithFixedDelay(() -> {
                // Also exercises an inline/caller-runs continuation from a system task.
                new TenantTaskDecorator().decorate(() -> observed.add(MDC.getCopyOfContextMap())).run();
            }, Duration.ofMillis(15));
            var first = observed.poll(5, TimeUnit.SECONDS);
            var next = observed.poll(5, TimeUnit.SECONDS);
            repeated.cancel(false);
            for (var tick : java.util.List.of(first, next)) {
                assertThat(tick).containsEntry("tenantId", "-").containsEntry("role", "SYSTEM");
                assertThat(tick.get("traceId")).matches("[0-9a-f]{32}");
            }
            assertThat(first.get("traceId")).isNotEqualTo(next.get("traceId"));
        } finally {
            scheduler.shutdown();
        }
    }
}
