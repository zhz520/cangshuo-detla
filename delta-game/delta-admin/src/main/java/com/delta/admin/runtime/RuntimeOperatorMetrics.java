package com.delta.admin.runtime;

import com.delta.common.tenant.TenantRegistry;
import com.delta.notification.service.NotificationDeliveryJobs;
import com.delta.notification.service.NotificationDeliveryJobs.Channel;
import com.delta.notification.service.NotificationDeliveryJobs.Poll;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class RuntimeOperatorMetrics {
    public enum State { PENDING, RETRY, SENDING, SENT, FAILED, EXPIRED, DELIVERY_UNKNOWN }
    public record Counts(Map<State, Long> byStatus, long other, long backlog, long failedEnqueuedInWindow) {}
    public record Queue(Counts counts, Poll poll) {}
    public record Pool(int active, int idle, int maximum) {}
    public record Thresholds(int backlog, int retries, int recentFailures, int failureWindowHours,
                             int stalePollSeconds, int diskWarnBelowPercent, int diskCriticalBelowPercent) {
        String diskAlert(Integer usablePercent) {
            if (usablePercent == null) return "DISK_UNAVAILABLE";
            if (usablePercent < diskCriticalBelowPercent) return "DISK_CRITICAL";
            return usablePercent < diskWarnBelowPercent ? "DISK_LOW" : null;
        }
    }
    public record OperatorRuntimeSummary(Instant observedAt, Thresholds thresholds, Map<String, Queue> queues,
                           Integer diskUsablePercent, Pool pool, List<String> alerts) {
        public boolean isHealthy() { return alerts.isEmpty(); }
    }

    private final TenantRegistry tenants;
    private final DataSource source;
    private final NotificationDeliveryJobs jobs;
    private final String diskPath;
    private final Thresholds limits;

    public RuntimeOperatorMetrics(TenantRegistry tenants, DataSource source, NotificationDeliveryJobs jobs,
                                 @Value("${ops.runtime.disk-path:.}") String diskPath,
                                 @Value("${ops.runtime.backlog-threshold:100}") int backlog,
                                 @Value("${ops.runtime.retry-threshold:5}") int retries,
                                 @Value("${ops.runtime.failure-threshold:5}") int recentFailures) {
        if (backlog < 1 || retries < 1 || recentFailures < 1) {
            throw new IllegalArgumentException("Runtime queue thresholds must be positive");
        }
        this.tenants = tenants;
        this.source = source;
        this.jobs = jobs;
        this.diskPath = diskPath;
        limits = new Thresholds(backlog, retries, recentFailures, 24, 180, 15, 10);
    }

    public OperatorRuntimeSummary inspect() {
        RuntimeStorageProbe db = RuntimeStorageProbe.current(tenants, source);
        Instant now = Instant.now();
        List<String> alerts = new ArrayList<>();
        Pool pool = db.pool();
        boolean saturated = pool != null && pool.active() >= pool.maximum();
        if (pool == null) alerts.add("POOL_UNAVAILABLE");
        if (saturated) alerts.add("POOL_SATURATED");
        Integer disk = diskUsablePercent(diskPath);
        String diskAlert = limits.diskAlert(disk);
        if (diskAlert != null) alerts.add(diskAlert);

        Map<String, Queue> queues = new LinkedHashMap<>();
        Instant since = now.minus(Duration.ofHours(limits.failureWindowHours()));
        for (Channel channel : Channel.values()) {
            Counts counts = null;
            if (!saturated) {
                try {
                    counts = db.counts(channel, since, now);
                } catch (DataAccessException ignored) {
                    // Partial inspection: no invented zero, SQL, exception text or connection details in the signal.
                }
            }
            Poll poll = jobs.currentPoll(channel);
            String prefix = channel.name() + "_";
            if (counts == null) alerts.add(prefix + "COUNTS_UNAVAILABLE");
            else {
                if (counts.backlog() >= limits.backlog()) alerts.add(prefix + "BACKLOG");
                if (counts.byStatus().get(State.RETRY) >= limits.retries()) alerts.add(prefix + "RETRIES");
                if (counts.failedEnqueuedInWindow() >= limits.recentFailures()) alerts.add(prefix + "FAILURES");
                if (counts.byStatus().get(State.DELIVERY_UNKNOWN) > 0) alerts.add(prefix + "DELIVERY_UNKNOWN");
                if (counts.other() > 0) alerts.add(prefix + "UNKNOWN_STATUS");
            }
            switch (poll.outcome()) {
                case FAILED -> alerts.add(prefix + "POLL_FAILED");
                case NOT_RUN -> alerts.add(prefix + "POLL_NOT_RUN");
                case SKIPPED -> {
                    if (counts != null && counts.backlog() > 0) alerts.add(prefix + "PAUSED_WITH_BACKLOG");
                }
                case SUCCEEDED -> {
                    if (poll.lastSuccessfulPollAt().isBefore(now.minusSeconds(limits.stalePollSeconds()))) {
                        alerts.add(prefix + "POLL_STALE");
                    }
                }
            }
            queues.put(channel.table(), new Queue(counts, poll));
        }
        return new OperatorRuntimeSummary(now, limits, Map.copyOf(queues), disk, pool, List.copyOf(alerts));
    }

    // Only stat the operator-configured local directory's filesystem. No listing, creation, request path or fallback.
    static Integer diskUsablePercent(String configured) {
        if (configured == null || configured.isBlank()) return null;
        try {
            Path dir = Path.of(configured).toAbsolutePath().normalize();
            if (dir.getRoot().toString().startsWith("\\\\") || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)
                    || !dir.equals(dir.toRealPath())) return null;
            var store = Files.getFileStore(dir);
            return usablePercent(store.getUsableSpace(), store.getTotalSpace());
        } catch (IOException | InvalidPathException | SecurityException | UnsupportedOperationException ex) {
            return null;
        }
    }

    static Integer usablePercent(long usable, long total) {
        return total <= 0 || usable < 0 || usable > total ? null : (int) (100.0 * usable / total);
    }
}
