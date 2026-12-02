package com.delta.governance.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

public record PurchaseFeedResponse(boolean enabled, List<PurchaseFeedItem> items) {
    // Feed consent permits masked text only. Deliberately no avatar, user/order id or amount.
    public record PurchaseFeedItem(String productId, @JsonProperty("product_name") String productName,
                                   String nickname, long purchasedAtMs) {}
}
