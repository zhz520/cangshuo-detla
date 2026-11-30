package com.delta.common.order;

import com.delta.common.mapper.ScheduledTaskMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ExpiredOrderCancellation {
    private final ScheduledTaskMapper tasks;
    private final SkuStock stock;

    /** The database deadline wins; scheduling and Redis can safely race. */
    @Transactional(rollbackFor=Exception.class)
    public boolean cancel(long orderId) {
        if (tasks.cancelSingleExpiredOrder(orderId) != 1) return false;
        tasks.insertOrderProgress(orderId,"PENDING_PAYMENT","CANCELLED","超时未支付，系统自动取消");
        tasks.releaseCouponForCancelledOrder(orderId);
        stock.releaseCancelled(orderId);
        return true;
    }
}
