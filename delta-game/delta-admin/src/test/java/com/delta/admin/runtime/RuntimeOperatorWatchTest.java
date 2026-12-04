package com.delta.admin.runtime;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantProperties;
import com.delta.common.tenant.TenantRegistry;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class RuntimeOperatorWatchTest {
    @Test void emitsOneLocalAlertPerChangeAndRecoveryPerTenantWithoutPrintingExceptions() {
        var properties = new TenantProperties();
        properties.setEnabled(true);
        for (String id : List.of("alpha", "bravo")) {
            var def = new TenantProperties.Tenant();
            def.setHosts(List.of(id + ".invalid"));
            properties.getTenants().put(id, def);
        }
        var active = new AtomicBoolean(true);
        var metrics = mock(RuntimeOperatorMetrics.class);
        when(metrics.inspect()).thenAnswer(call -> {
            if (active.get() && "bravo".equals(TenantContext.requireId())) {
                throw new IllegalStateException("private fixture detail");
            }
            return snapshot(active.get() ? List.of("EMAIL_FAILURES") : List.of());
        });
        var watch = new RuntimeOperatorWatch(new TenantRegistry(properties), metrics);
        var logger = (Logger) LoggerFactory.getLogger(RuntimeOperatorWatch.class);
        var captured = new ListAppender<ILoggingEvent>();
        captured.setContext(logger.getLoggerContext());
        captured.start();
        Level originalLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        logger.addAppender(captured);
        // A cached Spring context can already hold TenantScheduler's process-wide job
        // lock. Test alert transitions directly; the scheduler contract has its own test.
        Runnable inspectBoth = () -> List.of("alpha", "bravo").forEach(tenant ->
                TenantContext.runAs(tenant, () -> ReflectionTestUtils.invokeMethod(watch, "inspectTenant")));
        try {
            inspectBoth.run();
            inspectBoth.run();
            active.set(false);
            inspectBoth.run();
            inspectBoth.run();
            assertThat(captured.list).extracting(ILoggingEvent::getFormattedMessage).containsExactlyInAnyOrder(
                    "runtime_operator scope=alpha signal=ALERT codes=[EMAIL_FAILURES]",
                    "runtime_operator scope=bravo signal=ALERT codes=[INSPECTION_UNAVAILABLE]",
                    "runtime_operator scope=alpha signal=RECOVERED",
                    "runtime_operator scope=bravo signal=RECOVERED");
            assertThat(TenantContext.currentIdOrNull()).isNull();
        } finally {
            logger.detachAppender(captured);
            logger.setLevel(originalLevel);
            captured.stop();
            watch.close();
        }
    }

    @Test void slowSamplingDoesNotBlockDeliverySchedulerOrQueueUpMoreInspections() throws Exception {
        var metrics = mock(RuntimeOperatorMetrics.class);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var finished = new CountDownLatch(1);
        when(metrics.inspect()).thenAnswer(call -> {
            entered.countDown();
            try { release.await(5, TimeUnit.SECONDS); } finally { finished.countDown(); }
            return snapshot(List.of());
        });
        var watch = new RuntimeOperatorWatch(new TenantRegistry(new TenantProperties()), metrics);
        try {
            watch.sample();
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            watch.sample();
            release.countDown();
            assertThat(finished.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            release.countDown();
            watch.close();
        }
        verify(metrics, times(1)).inspect();
    }

    private RuntimeOperatorMetrics.OperatorRuntimeSummary snapshot(List<String> alerts) {
        return new RuntimeOperatorMetrics.OperatorRuntimeSummary(java.time.Instant.now(), null, Map.of(), null, null, alerts);
    }
}
