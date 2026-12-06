package com.delta.pay.service;

import com.delta.pay.entity.Payment;

/** Cross-module callback for PLAYER_REWARD payment settlement and original-route refund outcomes. */
public interface RewardPaymentHook {
    /**
     * Settle a verified PLAYER_REWARD payment inside the payment callback transaction.
     * Returning false instructs the payment layer to issue an automatic original-route refund.
     */
    boolean onRewardPaid(Payment payment);

    void onRewardRefundSucceeded(Payment payment);

    void onRewardRefundFailed(Payment payment);
}
