package com.delta.common.job.task;

import com.delta.common.event.OrderConfirmedEvent;
import com.delta.common.mapper.ScheduledTaskMapper;
import com.delta.common.tenant.LeasedTenantJobs;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class OrderAutoCompleteTask {
    private final ScheduledTaskMapper scheduledTaskMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final LeasedTenantJobs jobs;
    private final ScheduledFulfillment fulfillment;

    @Scheduled(cron = "0 */10 * * * ?")
    public void execute() {
        jobs.run("order-auto-complete", this::executeForTenant);
    }

    /** 先完成待确认订单的条件更新，更新成功才写进度、通知并发布确认事件。 */
    void executeForTenant() {
        for (Long id : scheduledTaskMapper.selectAutoConfirmOrderIds()) {
            fulfillment.run(id, () -> {
                if (scheduledTaskMapper.confirmExpiredOrder(id) != 1) return;
                scheduledTaskMapper.insertOrderProgress(id, "COMPLETED", "CONFIRMED", "系统自动确认");
                var user = (Number) scheduledTaskMapper.selectOrderRecipients(id).get("user_id");
                if (user != null) scheduledTaskMapper.insertSystemNotification("USER", user.longValue(),
                        "订单自动确认", "您的订单已超时自动确认，服务已完成", "ORDER", id);
                eventPublisher.publishEvent(new OrderConfirmedEvent(this, id, "SYSTEM"));
            });
        }
    }
}
