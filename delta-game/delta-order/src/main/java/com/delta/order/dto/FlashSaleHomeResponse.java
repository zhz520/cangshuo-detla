package com.delta.order.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record FlashSaleHomeResponse(long serverNow, List<FlashSaleHomeItem> items) {
    public record FlashSaleHomeItem(long id, String name, long productId, String productName,
                                    String productImage, BigDecimal originalPrice, BigDecimal price,
                                    int soldCount, int totalStock, int remainingStock,
                                    String startsAt, String endsAt, long startsAtMs, long endsAtMs,
                                    long serverNow, String state, boolean published, boolean enabled,
                                    boolean syncProductStatus, LocalDateTime createdAt) {}
}
