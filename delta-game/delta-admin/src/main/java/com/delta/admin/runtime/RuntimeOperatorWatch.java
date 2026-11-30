package com.delta.admin.runtime;

import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantRegistry;
import com.delta.common.tenant.BackgroundJobOutcome;
import org.springframework.context.ApplicationEventPublisher;
import com.delta.common.tenant.TenantScheduler;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Local, noninteractive signal. No external notifier, payload samples or dependency on logging into the UI. */
@Component
@Slf4j
@RequiredArgsConstructor
public class RuntimeOperatorWatch {
    @org.springframework.beans.factory.annotation.Autowired private ApplicationEventPublisher outcomes;
    private final TenantRegistry tenants;
    private final RuntimeOperatorMetrics metrics;
    private final ConcurrentHashMap<String, List<String>> previous = new ConcurrentHashMap<>();
    // Never hold up delivery on Spring's scheduler or build a second backlog if the database is slow.
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS,
            new SynchronousQueue<>(), task -> {
                Thread thread = new Thread(task, "runtime-operator-inspection");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.DiscardPolicy());

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void sample() {
        worker.execute(this::sampleTenants);
    }

    void sampleTenants() { TenantScheduler.runLocal("runtime-operator-inspection", tenants, this::inspectTenant); }

    private void inspectTenant() {
        String scope = tenants.isSharedEnabled() ? TenantContext.requireId() : "instance";
        List<String> alerts;
        try {
            alerts = metrics.inspect().alerts();
        } catch (RuntimeException ignored) {
            BackgroundJobOutcome.record(outcomes, "runtime-operator-inspection", "node_failed");
            alerts = List.of("INSPECTION_UNAVAILABLE");
        }
        List<String> before = previous.put(scope, alerts);
        if (!alerts.isEmpty() && !alerts.equals(before)) {
            log.warn("runtime_operator scope={} signal=ALERT codes={}", scope, alerts);
        } else if (alerts.isEmpty() && before != null && !before.isEmpty()) {
            log.info("runtime_operator scope={} signal=RECOVERED", scope);
        }
    }

    @PreDestroy
    void close() { worker.shutdownNow(); }
}
