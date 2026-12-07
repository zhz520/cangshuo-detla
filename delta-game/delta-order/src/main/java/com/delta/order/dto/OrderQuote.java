package com.delta.order.dto;

import lombok.Data;
import java.math.BigDecimal;

@Data
public class OrderQuote {
    public record SelectedAddon(long id, String name, BigDecimal price) {}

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
    /** Internal paid fulfillment level; not a separate option in the client quote contract. */
    @com.fasterxml.jackson.annotation.JsonIgnore
    private Integer paidPlayerLevelId;
    private String playerLevelName;
    private BigDecimal baseAmount;
    private java.util.List<SelectedAddon> addons;
    private BigDecimal addonAmount;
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
