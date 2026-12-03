package com.delta.marketing.listener;

import com.delta.common.event.BusinessEvent;
import com.delta.marketing.wheel.LuckyWheelService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Synchronous: payment and the grant commit together; a completed refund and revocation commit together. */
@Component
@RequiredArgsConstructor
public class LuckyWheelOrderListener {
    private final LuckyWheelService wheel;

    @EventListener
    public void onOrderEvent(BusinessEvent event) {
        if (event.getOrderId() == null || !"USER".equals(event.getUserType())) return;
        switch (event.getEventType()) {
            case "ORDER_PAID" -> {
                if (event.getUserId() != null) wheel.onPaid(event.getOrderId(), event.getUserId());
            }
            case "ORDER_REFUNDED", "REFUND_SUCCEEDED" -> wheel.onRefunded(event.getOrderId());
            default -> { }
        }
    }
}
