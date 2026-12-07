package com.delta.order.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.delta.common.enums.OrderStatusEnum;
import com.delta.common.event.BusinessEvent;
import com.delta.common.exception.BusinessException;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.common.order.OrderLifecycleGuard;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderProgress;
import com.delta.order.service.OrderAssignmentRules;
import com.delta.order.service.OrderDispatchRelease;
import com.delta.order.service.OrderPlayerService;
import com.delta.order.service.OrderPricingService;
import com.delta.order.service.OrderProgressService;
import com.delta.order.service.OrderService;
import com.delta.system.service.SysConfigService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Assignment commands run under the transaction opened by the order service. */
record OrderAssignmentCommands(OrderService orders, JdbcTemplate jdbc, OrderPlayerService orderPlayerService,
                               OrderProgressService orderProgressService, OrderPricingService orderPricing,
                               CrossModuleMapper crossModuleMapper, SysConfigService sysConfigService,
                               ApplicationEventPublisher eventPublisher) {
    void designateByCustomer(Long orderId, Long playerId, Long customerId, String customerType) {
        if (customerId == null || !("USER".equals(customerType) || "GUEST".equals(customerType)))
            throw new BusinessException(403, "仅订单客户可指定打手");
        if (playerId == null || playerId <= 0) throw new BusinessException(400, "请选择打手");
        Order order = orders.getById(orderId);
        requireVisibleOrder(order);
        if (!customerId.equals(order.getUserId()) && !("USER".equals(customerType) && order.getUserId() != null
                && crossModuleMapper.countGuestLink(customerId, order.getUserId()) > 0))
            throw new BusinessException(404, "订单不存在");
        if (!"PAID".equals(order.getStatus()) || order.getPlayerId() != null)
            throw new BusinessException(409, "订单已分配或状态已变化，请刷新");
        if (!OrderDispatchRelease.canGrabAfterRelease(orders, orderId, playerId))
            throw new BusinessException(409, "该打手的原指派已解除，请联系平台重新指派");
        assignOrder(orderId, playerId, customerType, customerId);
    }

    void assignOrder(Long orderId, Long playerId, String operatorType, Long operatorId) {
        Order order = orders.getById(orderId);
        requireVisibleOrder(order);
        OrderAssignmentRules.requireAssignable(order);
        if ("CS".equalsIgnoreCase(operatorType)) {
            // The controller's scope check may predate a simultaneous admin reassignment.
            // csId is not a mapped entity field; read its current value under the parent lock.
            order.setCsId(jdbc.queryForObject("SELECT cs_id FROM `order` WHERE id=? FOR UPDATE",Long.class,orderId));
        }
        OrderAssignmentRules.requireStaffAssignmentScope(order,operatorType,operatorId);
        OrderAssignmentRules.requireVerifiablePrimary(order, playerId);
        OrderLifecycleGuard.requireFulfillable(jdbc, orderId);
        OrderLifecycleGuard.requireUnbookedFulfillment(jdbc, orderId);
        String currentStatus = order.getStatus();
        Long previousPlayerId = order.getPlayerId();
        Long designatedPlayerId = order.getDesignatedPlayerId();
        boolean reassign = OrderStatusEnum.ASSIGNED.name().equals(currentStatus);
        if (reassign && previousPlayerId != null && previousPlayerId.equals(playerId)) {
            throw new BusinessException("订单已指派给该打手，无需重复指派");
        }
        OrderAssignmentRules.requireNotParticipating(orderPlayerService,orderId,playerId);
        // 与自主接单共用打手行锁，确保下班操作和并发指派不会绕过接单限制。
        if (crossModuleMapper.lockActivePlayer(playerId) == null) {
            throw new BusinessException("目标打手状态不可用，无法指派");
        }
        OrderAssignmentRules.requireRequestedLevel(order, () -> crossModuleMapper.selectPlayerLevelForUpdate(playerId));
        boolean customerSelection = "USER".equals(operatorType) || "GUEST".equals(operatorType);
        if (customerSelection) {
            BigDecimal paidRate = order.getPriceIncreaseRate() == null ? BigDecimal.ZERO : order.getPriceIncreaseRate();
            if (orderPricing.reassignmentRate(orderId, playerId).compareTo(paidRate) > 0)
                throw new BusinessException(400, "所选打手需要加价，请在下单时选择该打手");
        }
        OrderAssignmentRules.requireCapacity(crossModuleMapper, sysConfigService, playerId);
        boolean clearedDesignated = order.getDesignatedPlayerId() != null && !order.getDesignatedPlayerId().equals(playerId);
        order.setPlayerId(playerId);
        order.setAssignTime(LocalDateTime.now());
        if (clearedDesignated) order.setDesignatedPlayerId(null);
        String normalizedOperatorType = normalizeAssignOperatorType(operatorType);
        if(operatorId!=null&&java.util.Set.of("ADMIN","CS").contains(normalizedOperatorType))jdbc.update("UPDATE order_finance_snapshot SET cs_id=COALESCE(cs_id,(SELECT cs_id FROM `order` WHERE id=?),?) WHERE order_id=?",orderId,"CS".equals(normalizedOperatorType) ? operatorId : null,orderId);
        String progressContent = buildAssignProgressContent(normalizedOperatorType, reassign)
                + (clearedDesignated ? "（已解除原指定打手）" : "");
        LocalDateTime now = LocalDateTime.now();
        if (previousPlayerId != null && !previousPlayerId.equals(playerId))
            OrderDispatchRelease.rememberFormer(orderPlayerService, orderId, previousPlayerId, now);
        if (clearedDesignated && !designatedPlayerId.equals(previousPlayerId))
            OrderDispatchRelease.rememberFormer(orderPlayerService, orderId, designatedPlayerId, now);
        if (!orders.update(null, new LambdaUpdateWrapper<Order>()
                .eq(Order::getId, orderId)
                .set(Order::getPlayerId, playerId)
                .set(Order::getAssignTime, order.getAssignTime())
                .set(clearedDesignated || customerSelection, Order::getDesignatedPlayerId, customerSelection ? playerId : null)
                .set(Order::getStatus, OrderStatusEnum.ASSIGNED.name())
                .set(Order::getUpdatedAt, now))) throw new BusinessException(409, "订单指派未保存");
        addProgress(order.getId(), currentStatus, OrderStatusEnum.ASSIGNED.name(),
                normalizedOperatorType, operatorId, progressContent);
        if (previousPlayerId != null && !previousPlayerId.equals(playerId)) {
            eventPublisher.publishEvent(new BusinessEvent(this, "ORDER_REASSIGNED",
                    "PLAYER", previousPlayerId, orderId, "订单已被重新指派给其他打手"));
        }
        if (clearedDesignated && !designatedPlayerId.equals(previousPlayerId)) {
            eventPublisher.publishEvent(new BusinessEvent(this, "ORDER_REASSIGNED",
                    "PLAYER", designatedPlayerId, orderId, "客户指定订单已改派"));
        }
        if (clearedDesignated && order.getUserId() != null) {
            eventPublisher.publishEvent(new BusinessEvent(this, "ORDER_REASSIGNED",
                    "USER", order.getUserId(), orderId, "原指定打手暂无法接单，平台已为您重新指派打手"));
        }
        // 通知打手有新指派订单
        eventPublisher.publishEvent(new BusinessEvent(this, "ORDER_ASSIGNED",
                "PLAYER", playerId, orderId, reassign ? "您有一笔重新指派的订单，请确认" : "您有一笔新的指派订单，请确认"));
    }

    private static void requireVisibleOrder(Order order) {
        if (order == null || Integer.valueOf(1).equals(order.getArchived()))
            throw new BusinessException(404, "订单不存在");
    }

    private String normalizeAssignOperatorType(String operatorType) {
        if ("ADMIN".equals(operatorType) || "CS".equals(operatorType) || "USER".equals(operatorType) || "GUEST".equals(operatorType)) {
            return operatorType;
        }
        return "SYSTEM";
    }

    private String buildAssignProgressContent(String operatorType, boolean reassign) {
        return switch (operatorType) {
            case "ADMIN" -> reassign ? "管理员重新指派打手" : "管理员指派打手";
            case "CS" -> reassign ? "客服重新指派打手" : "客服指派打手";
            case "USER", "GUEST" -> reassign ? "用户重新指定打手" : "用户指定打手";
            default -> reassign ? "系统重新指派打手" : "系统指派打手";
        };
    }

    private void addProgress(Long orderId, String from, String to, String operatorType, Long operatorId, String content) {
        OrderProgress progress = new OrderProgress();
        progress.setOrderId(orderId);
        progress.setType("STATUS_CHANGE");
        progress.setFromStatus(from);
        progress.setToStatus(to);
        progress.setOperatorType(operatorType);
        progress.setOperatorId(operatorId);
        progress.setContent(content);
        progress.setCreatedAt(LocalDateTime.now());
        orderProgressService.save(progress);
    }
}
