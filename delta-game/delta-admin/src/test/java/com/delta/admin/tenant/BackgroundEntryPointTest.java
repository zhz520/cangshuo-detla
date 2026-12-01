package com.delta.admin.tenant;

import com.delta.common.tenant.LeasedTenantJobs;
import com.delta.common.tenant.TenantScheduler;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.*;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Each new trigger needs an explicit scope decision; a lost event cannot be retried as a tick. */
@AnalyzeClasses(packages = "com.delta", importOptions = ImportOption.DoNotIncludeTests.class)
class BackgroundEntryPointTest {
    private static final String SYSTEM = "ChatWebSocketHandler.closeStaleUnauthenticated";
    private static final Set<String> NODE = Set.of("ThumbnailCacheCleaner.scheduledCleanup",
            "PlatformReporter.report", "RuntimeOperatorWatch.sample");
    private static final Set<String> LEASED = Set.of("IdentityVerificationCleanup.clearAbandonedDrafts",
            "WechatTemplateSetupJobs.tick", "WechatTemplateSetupJobs.checkSchemeUpdates",
            "NotificationDeliveryJobs.pollWechat", "NotificationDeliveryJobs.pollSms", "NotificationDeliveryJobs.pollEmail",
            "FlashSaleService.releaseExpired", "FlashSaleService.syncVisibility", "WxPaymentRecoveryTask.recover", "WithdrawNotifyTask.execute",
            "TeammateTimeoutTask.execute", "TeammateInviteTimeoutTask.execute", "StatisticsTask.execute",
            "OrderAutoCompleteTask.execute", "OrderAutoCancelTask.execute", "PendingIncomeReleaseTask.run");
    private static final Set<String> EVENTS = Set.of("EmailNotificationService.onBusinessEvent",
            "WxSubscribeMessageServiceImpl.sendAsync", "NotificationEventListener.onBusinessEvent",
            "NotificationEventListener.onOrderConfirmed");

    @ArchTest static void allProductionTriggersHaveAnExecutionPolicy(JavaClasses classes) {
        var periodic = new HashSet<String>(); var events = new HashSet<String>();
        for (var type : classes) for (JavaMethod method : type.getMethods()) {
            var key = type.getSimpleName() + "." + method.getName();
            if (method.isAnnotatedWith(Scheduled.class)) {
                assertThat(periodic.add(key)).as(key).isTrue();
                var owner = (SYSTEM.equals(key) || NODE.contains(key)) ? TenantScheduler.class : LeasedTenantJobs.class;
                var name = SYSTEM.equals(key) ? "runSystem" : NODE.contains(key) ? "runLocal" : "run";
                assertThat(type.getMethodCallsFromSelf()).as(key + " must use " + name)
                        .anyMatch(call -> call.getTargetOwner().isEquivalentTo(owner) && call.getTarget().getName().equals(name));
            }
            if (method.isAnnotatedWith(Async.class)) {
                assertThat(events.add(key)).as(key).isTrue();
                assertThat(method.getMethodCallsFromSelf()).as(key + " must not skip distinct events on contention")
                        .noneMatch(call -> call.getTargetOwner().isEquivalentTo(TenantScheduler.class)
                                || call.getTargetOwner().isEquivalentTo(LeasedTenantJobs.class));
            }
        }
        var expected = new HashSet<>(NODE); expected.addAll(LEASED); expected.add(SYSTEM);
        assertThat(periodic).isEqualTo(expected);
        assertThat(events).isEqualTo(EVENTS);
    }
}
