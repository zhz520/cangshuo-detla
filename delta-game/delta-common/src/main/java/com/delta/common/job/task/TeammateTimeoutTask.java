package com.delta.common.job.task;

import com.delta.common.mapper.ScheduledTaskMapper;
import com.delta.common.tenant.LeasedTenantJobs;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class TeammateTimeoutTask {
    private final ScheduledTaskMapper scheduledTaskMapper;
    private final LeasedTenantJobs jobs;
    private final ScheduledFulfillment fulfillment;

    @Scheduled(cron = "0 */10 * * * ?")
    public void execute() {
        jobs.run("teammate-timeout", this::executeForTenant);
    }

    /** 组队期限届满后释放整单回接单池；订单状态更新成功后才释放成员并通知双方。 */
    void executeForTenant() {
        for (Long id : scheduledTaskMapper.selectTeammateTimeoutOrderIds()) {
            fulfillment.runUnbooked(id, () -> {
                var recipients = scheduledTaskMapper.selectOrderRecipients(id);
                if (scheduledTaskMapper.releaseTeammateTimeoutOrder(id) != 1) return;
                scheduledTaskMapper.releaseOrderPlayers(id);
                scheduledTaskMapper.insertOrderProgress(id, "WAITING_TEAMMATE", "PAID", "组队超时，订单释放回接单池");
                var player = (Number) recipients.get("player_id");
                var user = (Number) recipients.get("user_id");
                if (player != null) scheduledTaskMapper.insertSystemNotification("PLAYER", player.longValue(),
                        "组队超时", "组队超时，订单已释放", "ORDER", id);
                if (user != null) scheduledTaskMapper.insertSystemNotification("USER", user.longValue(),
                        "订单重新派单", "打手组队超时，订单已重新进入接单池", "ORDER", id);
            });
        }
    }
}
