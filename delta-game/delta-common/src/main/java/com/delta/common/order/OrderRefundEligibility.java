package com.delta.common.order;

import java.util.Set;

/** Shared vocabulary for the read-only staff preview and the locked refund workflow. */
public final class OrderRefundEligibility {
    private OrderRefundEligibility() {}

    public static final Set<String> STATUSES = Set.of("PAID", "ASSIGNED", "ACCEPTED", "WAITING_TEAMMATE",
            "IN_PROGRESS", "COMPLETED", "CONFIRMED", "REVIEWED", "DISPUTED", "ARBITRATED");
    public static final String NO_REFUND_INSTRUCTION =
            "refund_no IS NULL AND COALESCE(refund_amount,0)=0 AND refund_time IS NULL";
    public static final String LIVE_PAYMENT = "(status<>'CLOSED' OR NOT (" + NO_REFUND_INSTRUCTION + "))";
    public static final String POSTED_REFUND_TX = "user_type='USER' AND type='REFUND'";
}
