package com.delta.common.job.task;

import com.delta.common.mapper.ScheduledTaskMapper;
import com.delta.common.tenant.LeasedTenantJobs;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class TeammateInviteTimeoutTask {
    private final ScheduledTaskMapper scheduledTaskMapper;
    private final LeasedTenantJobs jobs;
    private final ScheduledFulfillment fulfillment;

    @Scheduled(cron = "0 */5 * * * ?")
    public void execute() {
        jobs.run("teammate-invite-timeout", this::executeForTenant);
    }

    /** 只让已过期且尚未响应的队友邀请失效，不在这一任务中释放整单。 */
    void executeForTenant() {
        for (Long id : scheduledTaskMapper.selectExpiredInviteOrderIds()) {
            fulfillment.run(id, () -> {
                if (scheduledTaskMapper.expireTeammateInvites(id) == 0) return;
                var player = (Number) scheduledTaskMapper.selectOrderRecipients(id).get("player_id");
                if (player != null) scheduledTaskMapper.insertSystemNotification("PLAYER", player.longValue(),
                        "队友邀请超时", "您的队友邀请已超时，请重新邀请其他队友", "ORDER", id);
            });
        }
    }
}
