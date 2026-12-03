package com.delta.product.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** Counts successful, non-refunded orders, not units, display boosts, or mutable catalog counters. */
public final class ProductEffectiveSales {
    private static final String EFFECTIVE = """
            o.status IN ('PAID','ASSIGNED','ACCEPTED','WAITING_TEAMMATE','IN_PROGRESS','COMPLETED','CONFIRMED',
                         'REVIEWED','REFUNDING','DISPUTED','ARBITRATED','REFUNDED')
            AND EXISTS (
                SELECT 1 FROM payment p
                WHERE p.order_id=o.id AND p.user_id=o.user_id AND p.amount=o.amount AND p.biz_type='ORDER'
                  AND p.paid_at IS NOT NULL
                  AND (p.status IN ('PAID','REFUNDING','REFUND_FAILED') AND o.status<>'REFUNDED'
                       OR p.status='REFUNDED' AND p.refund_amount>0 AND p.refund_amount<p.amount)
                  AND COALESCE(p.refund_reason,'') NOT IN
                      ('迟到或重复支付自动原路退款','订单已超过支付期限，自动原路退款')
            )
            """;

    private ProductEffectiveSales() {}

    public static long forProduct(JdbcTemplate jdbc, long productId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM `order` o WHERE o.product_id=? AND " + EFFECTIVE, Long.class, productId);
    }

    public static Map<Long, Long> forProducts(JdbcTemplate jdbc, Collection<Long> ids) {
        Map<Long, Long> counts = new HashMap<>();
        if (!ids.isEmpty()) new NamedParameterJdbcTemplate(jdbc).query(
                "SELECT o.product_id, COUNT(*) AS paid_count FROM `order` o WHERE o.product_id IN (:ids) AND "
                        + EFFECTIVE + " GROUP BY o.product_id", Map.of("ids", ids),
                (org.springframework.jdbc.core.RowCallbackHandler) row -> counts.put(row.getLong(1), row.getLong(2)));
        return counts;
    }
}
