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
            "PlatformReporter.report", "RuntimeOperatorWatch.sample", "MediaLibraryJob.inventory", "MediaLibraryJob.daily");
    private static final Set<String> LEASED = Set.of("IdentityVerificationCleanup.clearAbandonedDrafts",
            "WechatTemplateSetupJobs.tick", "WechatTemplateSetupJobs.checkSchemeUpdates",
            "NotificationDeliveryJobs.pollWechat", "NotificationDeliveryJobs.pollSms", "NotificationDeliveryJobs.pollEmail",
            "FlashSaleService.releaseExpired", "FlashSaleService.syncVisibility", "WxPaymentRecoveryTask.recover", "WithdrawNotifyTask.execute",
            "TeammateTimeoutTask.execute", "TeammateInviteTimeoutTask.execute", "StatisticsTask.execute",
            "OrderAutoCompleteTask.execute", "OrderAutoCancelTask.execute", "PendingIncomeReleaseTask.run",
            "ChatComplianceAuditJob.tick");
    private static final Set<String> EVENTS = Set.of("EmailNotificationService.onBusinessEvent",
            "WxSubscribeMessageServiceImpl.sendAsync", "NotificationEventListener.onBusinessEvent",
            "NotificationEventListener.onOrderConfirmed");

    // Start at this tick, not the whole bean: a sibling tick must not satisfy its policy.
    // Worker submission can delegate via a local method reference (e.g. runtime sampling).
    private static boolean reachesPolicy(JavaMethod method, Class<?> owner, String name, Set<JavaMethod> seen) {
        if (!seen.add(method)) return false;
        if (method.getMethodCallsFromSelf().stream().anyMatch(call ->
                call.getTargetOwner().isEquivalentTo(owner) && call.getName().equals(name))) return true;
        return method.getAccessesFromSelf().stream()
                .filter(access -> access.getTargetOwner().equals(method.getOwner()))
                .flatMap(access -> access.getTarget().resolveMember().stream())
                .filter(JavaMethod.class::isInstance).map(JavaMethod.class::cast)
                .anyMatch(next -> reachesPolicy(next, owner, name, seen));
    }

    @ArchTest static void allProductionTriggersHaveAnExecutionPolicy(JavaClasses classes) {
        var periodic = new HashSet<String>(); var events = new HashSet<String>();
        for (var type : classes) for (JavaMethod method : type.getMethods()) {
            var key = type.getSimpleName() + "." + method.getName();
            if (method.isAnnotatedWith(Scheduled.class)) {
                assertThat(periodic.add(key)).as(key).isTrue();
                var owner = (SYSTEM.equals(key) || NODE.contains(key)) ? TenantScheduler.class : LeasedTenantJobs.class;
                var name = SYSTEM.equals(key) ? "runSystem" : NODE.contains(key) ? "runLocal" : "run";
                assertThat(reachesPolicy(method, owner, name, new HashSet<>())).as(key + " must reach " + name).isTrue();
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
