package com.delta.order.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.delta.common.exception.BusinessException;
import com.delta.common.order.OrderLifecycleGuard;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderPlayer;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.stream.Stream;

/** Explicitly returns an unaccepted order to the pool, without changing payment or attribution. */
public final class OrderDispatchRelease {
    private OrderDispatchRelease() {}

    public static void release(OrderService orders, OrderPlayerService players, Order locked, LocalDateTime now) {
        if (!orders.update(new LambdaUpdateWrapper<Order>().eq(Order::getId, locked.getId())
                .eq(Order::getStatus, locked.getStatus()).set(Order::getStatus, "PAID")
                .set(Order::getPlayerId, null).set(Order::getDesignatedPlayerId, null)
                .set(Order::getAssignTime, null).set(Order::getAcceptTime, null)
                .set(Order::getTeammateDeadline, null).set(Order::getUpdatedAt, now)))
            throw new BusinessException(409, "订单指派已变化，请刷新");
        for (Long id : Stream.of(locked.getPlayerId(), locked.getDesignatedPlayerId()).filter(Objects::nonNull).distinct().toList())
            rememberFormer(players, locked.getId(), id, now);
    }

    /** Unaccepted assignments have no PRIMARY row yet. Persist the fence before the next player can return to hall. */
    public static void rememberFormer(OrderPlayerService players, Long orderId, Long playerId, LocalDateTime now) {
        if (playerId == null || players.exists(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<OrderPlayer>()
                .eq(OrderPlayer::getOrderId, orderId).eq(OrderPlayer::getPlayerId, playerId)
                .apply(OrderLifecycleGuard.CLOSED_PRIMARY))) return;
        OrderPlayer history = new OrderPlayer();
        history.setOrderId(orderId);
        history.setPlayerId(playerId);
        history.setRole("PRIMARY");
        history.setStatus("RELEASED");
        history.setCreatedAt(now);
        if (!players.save(history)) throw new BusinessException(409, "原指派释放记录未保存");
    }

    // Shared by the hall and the authoritative acceptance path; parameter bound by MyBatis.
    public static final String FORMER_PRIMARY = "NOT EXISTS (SELECT 1 FROM order_player removed"
            + " WHERE removed.order_id=`order`.id AND removed.player_id={0} AND removed."
            + OrderLifecycleGuard.CLOSED_PRIMARY + ")";
    public static final String OPEN_COMPLAINT = "SELECT 1 FROM complaint c WHERE c.order_id=`order`.id AND c."
            + OrderLifecycleGuard.OPEN_COMPLAINT;

    public static boolean canGrabAfterRelease(OrderService orders, Long orderId, Long playerId) {
        return orders.exists(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<Order>()
                .eq(Order::getId, orderId).apply(FORMER_PRIMARY, playerId));
    }
}
