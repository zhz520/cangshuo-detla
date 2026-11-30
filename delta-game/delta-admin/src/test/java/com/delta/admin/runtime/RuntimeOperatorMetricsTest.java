package com.delta.admin.runtime;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.delta.common.exception.BusinessException;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantProperties;
import com.delta.common.tenant.TenantRegistry;
import com.delta.common.tenant.TenantRoutingDataSource;
import com.delta.notification.service.NotificationDeliveryJobs;
import com.delta.notification.service.NotificationDeliveryJobs.Channel;
import com.delta.notification.service.NotificationDeliveryJobs.Outcome;
import com.delta.notification.service.NotificationDeliveryJobs.Poll;
import com.zaxxer.hikari.HikariDataSource;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.delta.admin.runtime.RuntimeOperatorMetrics.State.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RuntimeOperatorMetricsTest {
    @TempDir Path dir;
    HikariDataSource pool = new HikariDataSource();
    TenantRegistry tenants = new TenantRegistry(new TenantProperties());
    NotificationDeliveryJobs jobs = mock(NotificationDeliveryJobs.class);
    JdbcTemplate jdbc;
    RuntimeOperatorMetrics metrics;

    @BeforeEach void setUp() {
        pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
        pool.setMaximumPoolSize(2);
        jdbc = new JdbcTemplate(pool);
        for (Channel channel : Channel.values()) {
            // No identity, message, error or other payload columns exist: this also exercises the SQL projection.
            jdbc.execute("CREATE TABLE " + channel.table() + "(status VARCHAR(32), created_at TIMESTAMP)");
        }
        when(jobs.currentPoll(any())).thenReturn(new Poll(Outcome.SUCCEEDED, Instant.now()));
        metrics = new RuntimeOperatorMetrics(tenants, pool, jobs, dir.toString(), 3, 2, 2);
    }

    @AfterEach void close() { pool.close(); }

    @Test void thresholdsAreInclusiveAndHistoricalFailuresAreCountedButDoNotPageForever() {
        Instant now = Instant.now().minusSeconds(1);
        for (String state : List.of("PENDING", "RETRY", "FAILED", "SENT", "SENDING", "EXPIRED")) {
            row(Channel.WECHAT, state, now);
        }
        row(Channel.WECHAT, "FAILED", now.minus(2, ChronoUnit.DAYS));
        row(Channel.WECHAT, "FAILED", now.plus(2, ChronoUnit.DAYS));
        var first = metrics.inspect();
        assertThat(first.alerts()).noneMatch(a -> a.startsWith("WECHAT_"));
        var counts = first.queues().get("wechat_notice_queue").counts();
        assertThat(counts.byStatus()).containsEntry(FAILED, 3L).containsEntry(EXPIRED, 1L)
                .containsEntry(SENDING, 1L).containsEntry(DELIVERY_UNKNOWN, 0L).hasSize(7);
        assertThat(counts.failedEnqueuedInWindow()).isOne();
        assertThat(first.queues().get("sms_notice_queue").counts().backlog()).isZero();
        row(Channel.WECHAT, "RETRY", now);
        row(Channel.WECHAT, "FAILED", now);
        row(Channel.SMS, "DELIVERY_UNKNOWN", now);
        row(Channel.EMAIL, "untrusted-label", now);
        var alert = metrics.inspect();
        assertThat(alert.alerts()).contains("WECHAT_BACKLOG", "WECHAT_RETRIES", "WECHAT_FAILURES",
                "SMS_DELIVERY_UNKNOWN", "EMAIL_UNKNOWN_STATUS");
        assertThat(alert.queues().get("wechat_notice_queue").counts().backlog()).isEqualTo(3);
        assertThat(alert.queues().get("email_notice_queue").counts().other()).isOne();
        assertThat(alert.toString()).doesNotContain("untrusted-label");
    }

    @Test void missingTableIsNotAnEmptyQueueAndFailedStaleAndPausedJobsRemainVisible() {
        jdbc.execute("DROP TABLE wechat_notice_queue");
        row(Channel.EMAIL, "PENDING", Instant.now());
        when(jobs.currentPoll(Channel.WECHAT)).thenReturn(new Poll(Outcome.FAILED, null));
        when(jobs.currentPoll(Channel.SMS)).thenReturn(new Poll(Outcome.SUCCEEDED, Instant.EPOCH));
        when(jobs.currentPoll(Channel.EMAIL)).thenReturn(new Poll(Outcome.SKIPPED, null));
        var snapshot = metrics.inspect();
        assertThat(snapshot.queues().get("wechat_notice_queue").counts()).isNull();
        assertThat(snapshot.queues().get("sms_notice_queue").counts()).isNotNull();
        assertThat(snapshot.isHealthy()).isFalse();
        assertThat(snapshot.alerts()).contains("WECHAT_COUNTS_UNAVAILABLE", "WECHAT_POLL_FAILED", "SMS_POLL_STALE",
                "EMAIL_PAUSED_WITH_BACKLOG");
    }

    @Test void noninteractiveWatchEmitsTheRealDatabaseThresholdWithoutAnHttpRequest() {
        var watch = new RuntimeOperatorWatch(tenants, metrics);
        var logger = (Logger) LoggerFactory.getLogger(RuntimeOperatorWatch.class);
        var capture = new ListAppender<ILoggingEvent>();
        capture.start();
        logger.addAppender(capture);
        try {
            row(Channel.SMS, "RETRY", Instant.now());
            row(Channel.SMS, "RETRY", Instant.now());
            watch.sampleTenants();
            watch.sampleTenants();
            assertThat(capture.list).singleElement().satisfies(event -> {
                assertThat(event.getLevel().toString()).isEqualTo("WARN");
                assertThat(event.getFormattedMessage()).contains("signal=ALERT", "SMS_RETRIES");
            });
            jdbc.update("DELETE FROM sms_notice_queue WHERE status='RETRY'");
            watch.sampleTenants();
            assertThat(capture.list).hasSize(2);
            assertThat(capture.list.get(1).getFormattedMessage()).doesNotContain("SMS_RETRIES");
        } finally {
            watch.close();
            logger.detachAppender(capture);
            capture.stop();
        }
    }

    @Test void exhaustedPoolIsMeasuredWithoutCheckingOutAnotherConnection() throws Exception {
        try (var first = pool.getConnection(); var second = pool.getConnection()) {
            var snapshot = metrics.inspect();
            assertThat(snapshot.pool()).isEqualTo(new RuntimeOperatorMetrics.Pool(2, 0, 2));
            assertThat(snapshot.queues().values()).allMatch(q -> q.counts() == null);
            assertThat(snapshot.alerts()).contains("POOL_SATURATED", "EMAIL_COUNTS_UNAVAILABLE");
        }
        assertThat(metrics.inspect().queues().get("sms_notice_queue").counts()).isNotNull();
        assertThat(RuntimeStorageProbe.current(tenants, new JdbcDataSource()).pool()).isNull();
    }

    @Test void diskOnlyStatsAnExistingDirectoryAndNeverCreatesOrReturnsPaths() throws Exception {
        Path missing = dir.resolve("not-created");
        Path file = Files.createFile(dir.resolve("not-a-directory"));
        assertThat(RuntimeOperatorMetrics.diskUsablePercent(dir.toString())).isBetween(0, 100);
        assertThat(RuntimeOperatorMetrics.diskUsablePercent(file.toString())).isNull();
        var unavailable = new RuntimeOperatorMetrics(tenants, pool, jobs, missing.toString(), 1, 1, 1).inspect();
        assertThat(unavailable.diskUsablePercent()).isNull();
        assertThat(unavailable.alerts()).contains("DISK_UNAVAILABLE");
        assertThat(unavailable.toString()).doesNotContain(dir.toString());
        assertThat(missing).doesNotExist();
        assertThat(unavailable.thresholds().diskAlert(9)).isEqualTo("DISK_CRITICAL");
        assertThat(unavailable.thresholds().diskAlert(10)).isEqualTo("DISK_LOW");
        assertThat(unavailable.thresholds().diskAlert(15)).isNull();
        assertThat(RuntimeOperatorMetrics.usablePercent(Long.MAX_VALUE / 2, Long.MAX_VALUE)).isEqualTo(50);
        assertThat(RuntimeOperatorMetrics.usablePercent(1, 0)).isNull();
    }

    @Test void sharedInspectionFailsBeforeAnyCheckoutWithoutBothContextAndARoutedDatabase() {
        var properties = new TenantProperties();
        properties.setEnabled(true);
        var definition = new TenantProperties.Tenant();
        definition.setHosts(List.of("alpha.invalid"));
        properties.getTenants().put("alpha", definition);
        var shared = new TenantRegistry(properties);
        var source = mock(DataSource.class);
        assertThatThrownBy(() -> RuntimeStorageProbe.current(shared, source)).isInstanceOf(BusinessException.class);
        TenantContext.runAs("alpha", () -> assertThatThrownBy(() -> RuntimeStorageProbe.current(shared, source))
                .isInstanceOf(BusinessException.class));
        var wrongRouter = new TenantRoutingDataSource(Map.of("bravo", source));
        for (String scope : List.of("alpha", "bravo")) {
            TenantContext.runAs(scope, () -> assertThatThrownBy(() -> RuntimeStorageProbe.current(shared, wrongRouter))
                    .isInstanceOf(BusinessException.class));
        }
        TenantContext.runAs("alpha", () -> assertThatThrownBy(() -> RuntimeStorageProbe.current(tenants, source))
                .isInstanceOf(BusinessException.class));
        verifyNoInteractions(source);
    }

    private void row(Channel channel, String state, Instant created) {
        jdbc.update("INSERT INTO " + channel.table() + "(status, created_at) VALUES (?, ?)", state, Timestamp.from(created));
    }
}
