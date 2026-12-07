package com.delta.order.service;

import com.delta.common.order.OrderLifecycleGuard;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.exception.BusinessException;
import com.delta.order.entity.Order;
import org.springframework.jdbc.core.JdbcTemplate;

/** Refund history is authoritative even while the order still says PAID or ASSIGNED. */
public final class OrderAcceptanceRefund {
    private OrderAcceptanceRefund() {}

    // Use the same release states as fulfillment. A channel failure can still be retried.
    public static final String BLOCKING_REQUEST = "SELECT 1 FROM refund_request r WHERE r.order_id=`order`.id "
            + "AND r." + OrderLifecycleGuard.BLOCKING_REFUND;
    public static final String BLOCKING_CHANNEL = "SELECT 1 FROM payment p WHERE p.order_id=`order`.id AND "
            + OrderLifecycleGuard.ORDER_CHANNEL_REFUND;
    public static final String MESSAGE = "该订单已进入退款流程，无法接单";

    // Keep the ordinary scope error for a different player's assigned/designated order.
    public static boolean blocksPlayer(Order order, Long playerId, OrderService orders) {
        return (order.getPlayerId() == null || playerId.equals(order.getPlayerId()))
                && (order.getDesignatedPlayerId() == null || playerId.equals(order.getDesignatedPlayerId()))
                && blocks(order, orders);
    }

    // 订单仍显示已支付或已指派时，也要查退款申请，不能仅凭订单状态放行。
    public static boolean blocks(Order order, OrderService orders) {
        return "REFUNDING".equals(order.getStatus()) || "REFUNDED".equals(order.getStatus())
                || orders.exists(new LambdaQueryWrapper<Order>().eq(Order::getId, order.getId())
                        .and(q -> q.exists(BLOCKING_REQUEST).or().exists(BLOCKING_CHANNEL)));
    }

    /** Called after the parent order lock is acquired, before any acceptance writes. */
    public static void checkLockedOrder(Order order, Long playerId, OrderService orders, JdbcTemplate jdbc) {
        if (order == null || Integer.valueOf(1).equals(order.getArchived())) throw new BusinessException(404,"订单不存在");
        if (blocksPlayer(order, playerId, orders)) {
            jdbc.update("INSERT INTO operation_log(module,operation,operator_type,operator_id,target_type,target_id,detail) "
                            + "VALUES('order','ACCEPT_BLOCKED_REFUND','PLAYER',?,'order',?,?)",
                    playerId, order.getId(), MESSAGE);
            // 接单事务对此专用异常不回滚，保留拒绝审计；此时尚未写入任何接单结果。
            throw new AuditedDenial();
        }
    }

    /** Thrown only before any acceptance writes, after writing the denial audit. */
    public static final class AuditedDenial extends BusinessException {
        public AuditedDenial() { super(409, MESSAGE); }
    }
}
