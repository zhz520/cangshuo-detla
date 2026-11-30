package com.delta.common.job.task;

import com.delta.common.mapper.ScheduledTaskMapper;
import com.delta.common.tenant.LeasedTenantJobs;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class OrderAutoCancelTask {
    private final ScheduledTaskMapper scheduledTaskMapper;
    private final com.delta.common.order.ExpiredOrderCancellation cancellation;
    private final LeasedTenantJobs jobs;

    @Scheduled(cron = "0 */5 * * * ?")
    public void execute() {
        jobs.run("order-auto-cancel", this::executeForTenant);
    }

    private void executeForTenant() {
        // 先查出待取消订单ID
        List<Long> orderIds = scheduledTaskMapper.selectExpiredPendingOrderIds();
        if (orderIds.isEmpty()) return;
        int cancelled=0;
        for (Long orderId : orderIds) {
            LeasedTenantJobs.checkpoint();
            try {if(cancellation.cancel(orderId)) cancelled++;}
            catch (RuntimeException error) {LeasedTenantJobs.itemFailed();log.warn("超时订单取消失败，下一轮重试: {}",orderId,error);}
        }
        log.info("自动取消超时未支付订单: {}条", cancelled);
    }
}
