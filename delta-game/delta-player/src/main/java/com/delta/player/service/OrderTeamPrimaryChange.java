package com.delta.player.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.delta.common.chat.service.ChatSessionService;
import com.delta.common.chat.util.ChatParticipantId;
import com.delta.common.exception.BusinessException;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderPlayer;
import com.delta.order.service.*;
import com.delta.system.service.SysConfigService;
import java.time.LocalDateTime;
import java.util.*;

/** Called only after the transactional staff entry point locks and authorizes the order. */
record OrderTeamPrimaryChange(OrderService orders, OrderPlayerService members, CrossModuleMapper identities,
                              ChatSessionService chats, SysConfigService config, OrderTeamJournal journal) {
    void apply(Order order, OrderTeamService.Actor actor, OrderTeamService.Primary request,
               LocalDateTime now, List<OrderPlayer> roster) {
        Long orderId = order.getId();
        Long old = order.getPlayerId();
        if (request == null || request.playerId() == null)
            throw new BusinessException(400, "请选择主打手");
        if (!Objects.equals(old, request.expectedPrimaryId()) || Objects.equals(old, request.playerId()))
            throw new BusinessException(409, "主打手已变化或与当前选择相同");
        String reason = OrderTeamService.reason(request.reason(), old != null);
        Long next = request.playerId();
        OrderAssignmentRules.requireVerifiablePrimary(order, next);

        if (roster.stream().anyMatch(m -> next.equals(m.getPlayerId())))
            throw new BusinessException(409, "该打手已在队或已有待处理邀请");
        if (identities.lockActivePlayer(next) == null) throw new BusinessException(409, "打手不在线或不可接单");
        OrderAssignmentRules.requireRequestedLevel(order, () -> identities.selectPlayerLevelForUpdate(next));
        if (identities.countActivePlayerOrders(next) >= OrderAssignmentRules.maxConcurrent(config)) throw new BusinessException(409, "该打手进行中的订单已达上限");

        for (OrderPlayer m : roster) {
            if ("INVITED".equals(m.getStatus()) && "PLAYER".equals(m.getInvitedByType()) && Objects.equals(old, m.getInvitedBy()))
                OrderTeamService.changeStatus(members, m, "CANCELLED", now);
            if ("PRIMARY".equals(m.getRole())) OrderTeamService.changeStatus(members, m, "REPLACED", now);
        }
        var team = roster.stream().filter(m -> !"PRIMARY".equals(m.getRole()) && !"CANCELLED".equals(m.getStatus())).toList();
        OrderTeamShares.validateShares(order, team, config);
        OrderPlayer primary = new OrderPlayer();
        primary.setOrderId(orderId); primary.setPlayerId(next); primary.setRole("PRIMARY");
        primary.setStatus("ACCEPTED"); primary.setCreatedAt(now); primary.setAcceptedAt(now);
        if (!members.save(primary)) throw new BusinessException(409, "主打手未能保存");
        String status = "IN_PROGRESS".equals(order.getStatus()) ? "IN_PROGRESS" :
                OrderTeamService.acceptedCount(team) < OrderTeamService.required(order) ? "WAITING_TEAMMATE" : "ACCEPTED";
        boolean clearDesignated = order.getDesignatedPlayerId() != null && !next.equals(order.getDesignatedPlayerId());
        OrderDispatchRelease.rememberFormer(members, orderId, old, now);
        if (clearDesignated && !Objects.equals(old, order.getDesignatedPlayerId()))
            OrderDispatchRelease.rememberFormer(members, orderId, order.getDesignatedPlayerId(), now);
        if (!orders.update(new LambdaUpdateWrapper<Order>().eq(Order::getId, orderId)
                .set(Order::getPlayerId,next).set(Order::getAssignTime,now)
                .set(clearDesignated, Order::getDesignatedPlayerId, null)
                .set(Order::getAcceptTime,now).set(Order::getStatus,status)
                .set(Order::getTeammateDeadline,"WAITING_TEAMMATE".equals(status) ?
                        Optional.ofNullable(order.getTeammateDeadline()).filter(d -> d.isAfter(now)).orElse(now.plusHours(2)) : null)
                .set(Order::getUpdatedAt,now))) throw new BusinessException(409, "订单已变化");
        String detail = (old == null ? "指定主打手：" : "更换主打手：" + journal.displayName(old) + " → ") + journal.displayName(next)
                + (clearDesignated ? "（已解除原指定）" : "");
        journal.log(orderId, actor, "PRIMARY_CHANGED", detail, reason);
        if (order.getUserId()!=null) chats.findOrCreate(ChatParticipantId.encodeUser(order.getUserId()), ChatParticipantId.encodePlayer(next));
        for (var m:team) if ("TEAMMATE".equals(m.getRole()) && "ACCEPTED".equals(m.getStatus())) {
            chats.findOrCreate(ChatParticipantId.encodePlayer(next), ChatParticipantId.encodePlayer(m.getPlayerId()));
            journal.notice("PRIMARY_CHANGED","PLAYER",m.getPlayerId(),orderId,detail);
        }
        journal.notice("PRIMARY_CHANGED","PLAYER",old,orderId,"您已不再是本单主打手");
        if (clearDesignated && !Objects.equals(old, order.getDesignatedPlayerId()))
            journal.notice("PRIMARY_CHANGED","PLAYER",order.getDesignatedPlayerId(),orderId,"客户指定订单已改派");
        journal.notice("PRIMARY_CHANGED","PLAYER",next,orderId,"您已成为本单主打手");
        journal.notice("PRIMARY_CHANGED","USER",order.getUserId(),orderId,detail);
    }

}
