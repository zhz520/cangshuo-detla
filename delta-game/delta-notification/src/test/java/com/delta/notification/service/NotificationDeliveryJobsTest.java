package com.delta.notification.service;

import com.delta.common.tenant.LeasedTenantJobs;
import com.delta.common.tenant.ScheduleLeaseStore;

import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantProperties;
import com.delta.common.tenant.TenantRegistry;
import com.delta.common.sms.service.SmsGatewayClient;
import com.delta.notification.service.NotificationDeliveryJobs.Channel;
import com.delta.notification.service.NotificationDeliveryJobs.Outcome;
import org.junit.jupiter.api.Test;
import org.h2.jdbcx.JdbcDataSource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class NotificationDeliveryJobsTest {
    private LeasedTenantJobs leases;

    private LeasedTenantJobs leases(TenantRegistry tenants) {
        leases = new LeasedTenantJobs(tenants, mock(ScheduleLeaseStore.class, invocation -> true),
                event -> {}, "fixture", 30000, 900000);
        return leases;
    }
    @org.junit.jupiter.api.AfterEach void stop() { if (leases != null) leases.close(); }

    @Test
    void successBelongsToTheActualTenantPollAndSurvivesFailureOrSkip() throws Exception {
        var properties = new TenantProperties();
        properties.setEnabled(true);
        for (String id : List.of("alpha", "bravo")) {
            var tenant = new TenantProperties.Tenant();
            tenant.setHosts(List.of(id + ".invalid"));
            properties.getTenants().put(id, tenant);
        }
        var sms = mock(SmsNoticeService.class);
        when(sms.deliver()).thenAnswer(invocation -> "alpha".equals(TenantContext.requireId()));
        var tenants = new TenantRegistry(properties);
        var jobs = new NotificationDeliveryJobs(tenants, leases(tenants), mock(OfficialWechatService.class),
                sms, mock(EmailNotificationService.class));
        assertThat(TenantContext.callAs("alpha", () -> jobs.currentPoll(Channel.SMS).outcome())).isEqualTo(Outcome.NOT_RUN);
        jobs.pollSms();
        var first = TenantContext.callAs("alpha", () -> jobs.currentPoll(Channel.SMS));
        assertThat(first.outcome()).isEqualTo(Outcome.SUCCEEDED);
        assertThat(first.lastSuccessfulPollAt()).isNotNull();
        assertThat(TenantContext.callAs("bravo", () -> jobs.currentPoll(Channel.SMS)))
                .isEqualTo(new NotificationDeliveryJobs.Poll(Outcome.SKIPPED, null));
        assertThat(TenantContext.callAs("alpha", () -> jobs.currentPoll(Channel.EMAIL).lastSuccessfulPollAt())).isNull();

        doThrow(new IllegalStateException("fixture unavailable")).when(sms).deliver();
        jobs.pollSms(); // TenantScheduler handles exceptions outside the instrumented callback.
        assertThat(TenantContext.callAs("alpha", () -> jobs.currentPoll(Channel.SMS)))
                .isEqualTo(new NotificationDeliveryJobs.Poll(Outcome.FAILED, first.lastSuccessfulPollAt()));
        assertThat(TenantContext.callAs("bravo", () -> jobs.currentPoll(Channel.SMS).lastSuccessfulPollAt())).isNull();

        doReturn(false).when(sms).deliver();
        jobs.pollSms();
        assertThat(TenantContext.callAs("alpha", () -> jobs.currentPoll(Channel.SMS)))
                .isEqualTo(new NotificationDeliveryJobs.Poll(Outcome.SKIPPED, first.lastSuccessfulPollAt()));
        assertThat(TenantContext.currentIdOrNull()).isNull();
    }

    @Test
    void realEmptySmsPollAdvancesClockButDisabledOrBrokenQueueDoesNot() {
        var source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        var db = new JdbcTemplate(source);
        db.execute("CREATE TABLE sms_notice_queue(status VARCHAR, last_error VARCHAR, next_at TIMESTAMP, created_at TIMESTAMP)");
        var gateway = mock(SmsGatewayClient.class);
        var sms = new SmsNoticeService(db, gateway, mock(NotificationTemplateDataService.class));
        var tenants = new TenantRegistry(new TenantProperties());
        var jobs = new NotificationDeliveryJobs(tenants, leases(tenants),
                mock(OfficialWechatService.class), sms, mock(EmailNotificationService.class));
        jobs.pollSms();
        assertThat(jobs.currentPoll(Channel.SMS)).isEqualTo(new NotificationDeliveryJobs.Poll(Outcome.SKIPPED, null));
        when(gateway.enabled()).thenReturn(true);
        jobs.pollSms();
        var success = jobs.currentPoll(Channel.SMS);
        assertThat(success.outcome()).isEqualTo(Outcome.SUCCEEDED);
        assertThat(success.lastSuccessfulPollAt()).isNotNull();
        db.execute("ALTER TABLE sms_notice_queue DROP COLUMN next_at");
        jobs.pollSms();
        assertThat(jobs.currentPoll(Channel.SMS))
                .isEqualTo(new NotificationDeliveryJobs.Poll(Outcome.FAILED, success.lastSuccessfulPollAt()));
        db.execute("SHUTDOWN");
    }

    @Test
    void standaloneWechatAndEmailAreIndependent() {
        var wechat = mock(OfficialWechatService.class);
        var email = mock(EmailNotificationService.class);
        var tenants = new TenantRegistry(new TenantProperties());
        var jobs = new NotificationDeliveryJobs(tenants, leases(tenants), wechat,
                mock(SmsNoticeService.class), email);
        when(wechat.deliver()).thenReturn(true);
        jobs.pollWechat();
        jobs.pollEmail();
        assertThat(jobs.currentPoll(Channel.WECHAT).lastSuccessfulPollAt()).isNotNull();
        assertThat(jobs.currentPoll(Channel.EMAIL).outcome()).isEqualTo(Outcome.SKIPPED);
        assertThat(jobs.currentPoll(Channel.SMS).outcome()).isEqualTo(Outcome.NOT_RUN);
    }
}
