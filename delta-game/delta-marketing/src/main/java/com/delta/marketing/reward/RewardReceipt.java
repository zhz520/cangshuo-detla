package com.delta.marketing.reward;

import com.delta.common.customer.BuyerPrivacy;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.regex.Pattern;

/** Only expose the transfer and its original fee snapshot, never wallet balances or identity fields. */
public record RewardReceipt(Long id, Long orderId, String orderNo, String rewardNo,
                            BigDecimal amount, BigDecimal fee, BigDecimal income, BigDecimal feePercent,
                            String remark, String status, String paymentMethod, LocalDateTime createdAt) {
    private static final Pattern DOCUMENT = Pattern.compile("(?<![0-9])(?:[0-9]{17}[0-9Xx]|[0-9]{15})(?![0-9])");
    public static RewardReceipt from(Reward r) {
        if (r == null) return null;
        String note = r.getRemark();
        if (note != null) note = BuyerPrivacy.maskPhone(DOCUMENT.matcher(note).replaceAll("****"));
        return new RewardReceipt(r.getId(),r.getOrderId(),r.getOrderNo(),r.getRewardNo(),r.getAmount(),r.getFee(),
                r.getIncome(),r.getFeePercent(),note,r.getStatus(),r.getPaymentMethod(),r.getCreatedAt());
    }
}
