package com.delta.governance.service;

import com.delta.common.tenant.LeasedTenantJobs;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 按租户租约每小时检查一次授权中心策略，到达当日审查时段后自动提交昨日聊天记录。 */
@Component
@RequiredArgsConstructor
public class ChatComplianceAuditJob {
    private final LeasedTenantJobs jobs;
    private final ChatComplianceAuditService auditService;

    @Scheduled(cron = "0 15 * * * ?")
    public void tick() {
        jobs.run("chat-compliance-audit", auditService::runYesterdayIfDue);
    }
}
