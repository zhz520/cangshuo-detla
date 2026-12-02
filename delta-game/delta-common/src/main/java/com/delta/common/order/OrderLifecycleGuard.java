package com.delta.common.order;

import com.delta.common.exception.BusinessException;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;

/** Tenant connection + order row are the common serialization point. Call inside the writing transaction. */
public final class OrderLifecycleGuard {
    private OrderLifecycleGuard() {}

    // REFUNDED intentionally blocks new performance and settlement too. Unknown refund states fail closed.
    public static final String BLOCKING_REFUND = "status NOT IN ('ADMIN_REJECTED','REJECTED','CANCELLED')";
    public static final String OPEN_COMPLAINT = "status IN ('PENDING','PROCESSING','APPEALING')";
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
        if (hasBlockingClaim(jdbc, orderId)) throw new BusinessException(409, "订单存在退款或未结投诉，暂不能履约");
    }
}
