package com.delta.player.service;

import com.delta.common.customer.CsRoutingService;
import com.delta.common.exception.BusinessException;
import com.delta.order.entity.Order;
import com.delta.player.service.OrderTeamService.Actor;

/** Scope checks reused by both staff and participant team operations. */
final class OrderTeamAccess {
    private OrderTeamAccess() {}

    static void requireStaff(Actor actor) {
        if (!isStaff(actor.type())) throw new BusinessException(403, "仅工作人员可直接调整队伍");
    }

    static boolean isStaff(String type) {
        return "ADMIN".equals(type) || "CS".equals(type);
    }

    static void authorize(CsRoutingService csRouting, Order order, Actor actor, boolean writing) {
        if (actor.id() != null && "ADMIN".equals(actor.type())) return;
        if (actor.id() != null && "CS".equals(actor.type())) {
            if (writing) csRouting.assertCsCanWriteLockedOrder(order.getId(), actor.id());
            else csRouting.assertCsCanHandleOrder(order.getId(), actor.id());
            return;
        }
        if (actor.id() != null && "PLAYER".equals(actor.type()) && actor.id().equals(order.getPlayerId())) return;
        throw new BusinessException(403, "只有主打手、归属客服或有权限的管理员可以管理协同队伍");
    }
}
