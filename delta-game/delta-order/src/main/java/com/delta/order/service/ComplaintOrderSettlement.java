package com.delta.order.service;

import com.delta.order.entity.Order;
import org.springframework.jdbc.core.JdbcTemplate;

/** Called with the parent order locked; a posted ledger must never re-enter service. */
public final class ComplaintOrderSettlement {
    private ComplaintOrderSettlement() {}

    public static boolean isSettled(JdbcTemplate jdbc, Order order) {
        return Integer.valueOf(1).equals(order.getSettled()) || order.getSettleTime() != null
                || !jdbc.queryForList("SELECT order_id FROM order_settlement_ledger WHERE order_id=? FOR UPDATE",
                        Long.class, order.getId()).isEmpty();
    }
}
