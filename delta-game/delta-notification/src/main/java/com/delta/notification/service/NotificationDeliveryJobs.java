package com.delta.notification.service;

import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantRegistry;
import com.delta.common.tenant.LeasedTenantJobs;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

/** Process-local polling outcomes, not message delivery receipts. Empty successful polls count. */
@Component
@RequiredArgsConstructor
public class NotificationDeliveryJobs {
    public enum Channel {
        WECHAT("wechat"), SMS("sms"), EMAIL("email");

        private final String name;
        Channel(String name) { this.name = name; }
        public String table() { return name + "_notice_queue"; }
        String jobId() { return name + "-notice-delivery"; }
    }

    public enum Outcome { NOT_RUN, SUCCEEDED, SKIPPED, FAILED }
    public record Poll(Outcome outcome, Instant lastSuccessfulPollAt) {}
    private record Key(String scope, Channel channel) {}
    private static final Poll NOT_RUN = new Poll(Outcome.NOT_RUN, null);

    private final TenantRegistry tenants;
    private final LeasedTenantJobs jobs;
    private final OfficialWechatService wechat;
    private final SmsNoticeService sms;
    private final EmailNotificationService email;
    private final ConcurrentHashMap<Key, Poll> polls = new ConcurrentHashMap<>();

    @Scheduled(fixedDelay = 15_000, initialDelay = 30_000)
    public void pollWechat() { run(Channel.WECHAT, wechat::deliver); }

    @Scheduled(fixedDelay = 15_000, initialDelay = 45_000)
    public void pollSms() { run(Channel.SMS, sms::deliver); }

    @Scheduled(fixedDelay = 15_000, initialDelay = 15_000)
    public void pollEmail() { run(Channel.EMAIL, email::deliver); }

    public Poll currentPoll(Channel channel) { return polls.getOrDefault(key(channel), NOT_RUN); }

    private Key key(Channel channel) {
        return new Key(tenants.isSharedEnabled() ? TenantContext.requireId() : "instance", channel);
    }

    private void run(Channel channel, BooleanSupplier poll) {
        // Record inside the tenant callback. The outer scheduler also returns on failure or lock contention.
        jobs.run(channel.jobId(), () -> {
            Key key = key(channel);
            Instant previous = polls.getOrDefault(key, NOT_RUN).lastSuccessfulPollAt();
            try {
                polls.put(key, poll.getAsBoolean() ? new Poll(Outcome.SUCCEEDED, Instant.now())
                        : new Poll(Outcome.SKIPPED, previous));
            } catch (RuntimeException ex) {
                polls.put(key, new Poll(Outcome.FAILED, previous));
                throw ex;
            }
        });
    }
}
