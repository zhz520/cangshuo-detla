package com.delta.cs.service;

import com.delta.common.customer.CsRoutingService;
import com.delta.common.exception.BusinessException;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.order.entity.Order;
import com.delta.order.service.OrderService;
import com.delta.order.service.StaffOrderExceptions;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Order row first, request row second. Assignment transfer and every review share this parent lock. */
final class CsRescueReview {
    private CsRescueReview() {}

    static Map<Long, Order> listing(OrderService orders, List<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        return orders.list(StaffOrderExceptions.listQuery(null).eq(Order::getArchived, 0).in(Order::getId, ids)
                .apply("CS".equals(SecurityUtils.getUserType()), "(cs_id = {0} OR cs_id IS NULL)", SecurityUtils.getUserId()))
                .stream().collect(Collectors.toMap(Order::getId, Function.identity()));
    }

    static boolean canApprove(Order order, String status, Long expectedPrimary) {
        return order != null && expectedPrimary != null && Objects.equals(order.getPlayerId(), expectedPrimary)
                && "IN_PROGRESS".equals(order.getStatus()) && "PENDING".equals(status)
                && order.getStaffActionBlocks() != null && java.util.Arrays.stream(order.getStaffActionBlocks().split(","))
                .noneMatch(java.util.Set.of("CLAIM", "BOOKED", "LEVEL")::contains);
    }

    static Order lockOrder(OrderService orders, CsRoutingService routing, Long orderId, Long actorId) {
        String role = SecurityUtils.getUserType();
        if (actorId == null || !("ADMIN".equals(role) || "CS".equals(role)))
            throw new BusinessException(403, "无权审核履约申请");
        Order order = orders.getById(orderId);
        if (order == null || Integer.valueOf(1).equals(order.getArchived()))
            throw new BusinessException(404, "订单不存在");
        if ("CS".equals(role)) routing.assertCsCanWriteLockedOrder(orderId, actorId);
        return order;
    }
}
