package com.delta.order.dto;

import lombok.Data;
import java.math.BigDecimal;

@Data
public class OrderQuote {
    private Long productId;
    private String productName;
    private Long skuId;
    private String skuName;
    private int quantity = 1;
    /** Current unit price before applying player, membership and coupon adjustments. */
    private BigDecimal unitPrice;
    private boolean flashSale;
    private Long flashActivityId;
    private Long flashEndsAtMs;
    private Long serverNow;
    private Long designatedPlayerId;
    private Integer playerLevelId;
    private String playerLevelName;
    private BigDecimal baseAmount;
    private BigDecimal priceIncreaseRate;
    private BigDecimal priceIncreaseAmount;
    private String memberTier;
    private BigDecimal memberDiscountRate;
    private BigDecimal memberDiscountAmount;
    private Long couponId;
    private String couponName;
    private BigDecimal couponDiscountAmount;
    private BigDecimal amount;
}
