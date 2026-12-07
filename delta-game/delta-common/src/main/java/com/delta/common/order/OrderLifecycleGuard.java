package com.delta.common.order;

import com.delta.common.exception.BusinessException;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;

/** Tenant connection + order row are the common serialization point. Call inside the writing transaction. */
public final class OrderLifecycleGuard {
    private OrderLifecycleGuard() {}

    // REFUNDED intentionally blocks new performance and settlement too. Unknown refund states fail closed.
    public static final String BLOCKING_REFUND = "status NOT IN ('ADMIN_REJECTED','REJECTED','CANCELLED')";
    public static final String OPEN_COMPLAINT = "status IN ('PENDING','PROCESSING','APPEALING')";
    public static final String CLOSED_PRIMARY = "role='PRIMARY' AND status IN ('RELEASED','REPLACED','REJECTED')";
    public static final String ORDER_CHANNEL_REFUND =
            "p.biz_type='ORDER' AND (p.status IN ('REFUNDING','REFUND_FAILED','REFUNDED')"
                    + " OR COALESCE(p.refund_amount,0)>0)";
    private static final List<String> FULFILLMENT_BOOKS = List.of("order_settlement_ledger", "player_income_settlement",
            "order_settlement_refund", "player_refund_recovery", "player_reward", "invite_reward");
    public static final String PREMIUM_WITHOUT_LEVEL = "(requested_player_level_id IS NULL AND COALESCE(price_increase_amount,0)>0)";
    private static final String NON_COLLECTION = "NOT (COALESCE(user_type,'')='USER' AND COALESCE(type,'')='CONSUMPTION')";
    private static final Set<String> FULFILLABLE = Set.of("PAID", "ASSIGNED", "ACCEPTED",
            "WAITING_TEAMMATE", "IN_PROGRESS", "COMPLETED");

    public static void lockOrder(JdbcTemplate jdbc, Long orderId) {
        if (jdbc.queryForList("SELECT id FROM `order` WHERE id=? FOR UPDATE", Long.class, orderId).isEmpty())
            throw new BusinessException(404, "订单不存在");
    }

    /** Caller already owns the order lock. Locking reads, not an older InnoDB repeatable-read snapshot. */
    public static boolean hasBlockingClaim(JdbcTemplate jdbc, Long orderId) {
        return hasBlockingRefund(jdbc, orderId) || hasOpenComplaint(jdbc, orderId);
    }

    public static boolean hasBlockingRefund(JdbcTemplate jdbc, Long orderId) {
        return !jdbc.queryForList("SELECT id FROM refund_request WHERE order_id=? AND " + BLOCKING_REFUND
                + " LIMIT 1 FOR UPDATE", Long.class, orderId).isEmpty();
    }

    public static boolean hasOpenComplaint(JdbcTemplate jdbc, Long orderId) {
        return !jdbc.queryForList("SELECT id FROM complaint WHERE order_id=? AND " + OPEN_COMPLAINT
                + " LIMIT 1 FOR UPDATE", Long.class, orderId).isEmpty();
    }

    /** Common exclusion only. Individual commands still check ownership and their exact source state. */
    public static void requireFulfillable(JdbcTemplate jdbc, Long orderId) {
        List<Boolean> eligible = jdbc.query("SELECT status,settled FROM `order` WHERE id=? FOR UPDATE",
                (rs, i) -> !rs.getBoolean("settled") && FULFILLABLE.contains(rs.getString("status")), orderId);
        if (eligible.isEmpty()) throw new BusinessException(404, "订单不存在");
        if (!eligible.get(0)) throw new BusinessException(409, "当前订单状态不允许履约");
        if (hasBlockingClaim(jdbc, orderId) || !jdbc.queryForList("SELECT p.order_id FROM payment p WHERE p.order_id=? AND "
                + ORDER_CHANNEL_REFUND + " LIMIT 1 FOR UPDATE", Long.class, orderId).isEmpty())
            throw new BusinessException(409, "订单存在退款或未结投诉，暂不能履约");
    }

    /** 收款本身不是履约结算。改派、释放和调整队伍不得跨过后续入账或待结算边界。调用者已锁定订单。 */
    public static void requireUnbookedFulfillment(JdbcTemplate jdbc, Long orderId) {
        List<Boolean> pristine = jdbc.query("SELECT settled,settle_time,settle_amount FROM `order` WHERE id=? FOR UPDATE",
                (rs, i) -> !rs.getBoolean("settled") && rs.getTimestamp("settle_time") == null
                        && rs.getBigDecimal("settle_amount") == null, orderId);
        if (pristine.isEmpty()) throw new BusinessException(404, "订单不存在");
        if (!pristine.getFirst() || hasFulfillmentBooks(jdbc, orderId))
            throw new BusinessException(409, "订单已有账务、待结算或结算记录，不能调整履约人员");
    }

    private static boolean hasFulfillmentBooks(JdbcTemplate jdbc, Long id) {
        // Current locking reads: never trust a stale REPEATABLE READ snapshot.
        for (String table : FULFILLMENT_BOOKS) {
            if (!jdbc.queryForList("SELECT order_id FROM " + table + " WHERE order_id=? LIMIT 1 FOR UPDATE",
                    Long.class, id).isEmpty()) return true;
        }
        return !jdbc.queryForList("SELECT id FROM `transaction` WHERE related_order_id=? AND "
                + NON_COLLECTION + " LIMIT 1 FOR UPDATE", Long.class, id).isEmpty();
    }

    /** Read-only projection for staff controls. Never replaces the locking check on writes. */
    public static String bookedOrderPredicate() {
        return "COALESCE(`order`.settled,0)<>0 OR `order`.settle_time IS NOT NULL OR `order`.settle_amount IS NOT NULL OR "
                + FULFILLMENT_BOOKS.stream().map(table -> "EXISTS (SELECT 1 FROM " + table + " WHERE order_id=`order`.id)")
                .collect(Collectors.joining(" OR "))
                + " OR EXISTS (SELECT 1 FROM `transaction` WHERE related_order_id=`order`.id AND " + NON_COLLECTION + ")";
    }
}
