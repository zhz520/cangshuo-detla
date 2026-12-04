package com.delta.platform;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import com.delta.common.tenant.TenantRegistry;
import com.delta.common.tenant.BackgroundJobOutcome;
import org.springframework.context.ApplicationEventPublisher;
import com.delta.common.tenant.TenantScheduler;

/** 各节点逐租户刷新本地授权快照；一次同步失败不阻断后续租户。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PlatformReporter {
    @org.springframework.beans.factory.annotation.Autowired private ApplicationEventPublisher outcomes;
    private final PlatformRemote remote;
    @Autowired(required=false) private TenantRegistry tenantRegistry;
    @Scheduled(initialDelayString = "${platform.report.initial-delay-ms:15000}",
            fixedDelayString = "${platform.report.interval-ms:300000}")
    public void report() {
        TenantScheduler.runLocal("platform-snapshot-report", tenantRegistry,this::reportForTenant);
    }
    private void reportForTenant() {
        try { remote.refresh(); }
        catch (Exception error) { BackgroundJobOutcome.record(outcomes, "platform-snapshot-report", "node_failed"); log.warn("客户端授权与版本同步暂不可用：{}", error.getClass().getSimpleName()); }
    }
}
