package com.delta.marketing.listener;

import com.delta.common.event.BusinessEvent;
import com.delta.order.service.CouponRedemptionService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class CouponPaymentListener {
    private final CouponRedemptionService coupons;

    // 订单已支付才核销占用的券，核销以订单为关联键。
    @EventListener
    public void onOrderPaid(BusinessEvent event) {
        if ("ORDER_PAID".equals(event.getEventType()) && event.getOrderId() != null)
            coupons.consume(event.getOrderId());
    }
}
