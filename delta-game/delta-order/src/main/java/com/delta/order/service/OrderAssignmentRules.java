package com.delta.order.service;

import com.delta.common.domain.OrderCapacity;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.delta.common.enums.OrderStatusEnum;
import com.delta.common.exception.BusinessException;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderPlayer;
import com.delta.system.service.SysConfigService;

import java.util.function.Supplier;

public final class OrderAssignmentRules {
    private OrderAssignmentRules() {}

    public static void requireAssignable(Order order) {
        if (order == null) throw new BusinessException(404, "订单不存在");
        String status = order.getStatus();
        if (!OrderStatusEnum.PAID.name().equals(status) && !OrderStatusEnum.ASSIGNED.name().equals(status))
            throw new BusinessException("当前状态不允许指派, 实际:" + status);
    }

    public static void requireStaffAssignmentScope(Order locked, String role, Long actor) {
        if ("CS".equalsIgnoreCase(role) && (actor==null || locked.getCsId()!=null && !locked.getCsId().equals(actor)))
            throw new BusinessException(403,"订单已转交其他客服");
    }

    public static int maxConcurrent(SysConfigService config) {
        return OrderCapacity.limit(config.getConfigValue(OrderCapacity.KEY, OrderCapacity.DEFAULT));
    }

    // Used under the order lock before either reserving or accepting the primary slot.
    public static void requireNotParticipating(OrderPlayerService members, Long orderId, Long playerId) {
        var query=new LambdaQueryWrapper<OrderPlayer>()
                .eq(OrderPlayer::getOrderId,orderId)
                .eq(OrderPlayer::getPlayerId,playerId)
                .apply("(status='ACCEPTED' OR (status='INVITED' AND (invite_deadline IS NULL OR invite_deadline>CURRENT_TIMESTAMP)))");
        if (members.count(query)>0) throw new BusinessException(409,"该打手已在队或已有待处理邀请");
    }

    public static void requireCapacity(CrossModuleMapper orders, SysConfigService config, Long playerId) {
        int limit=maxConcurrent(config), used=activeOrders(orders,playerId);
        if (used>=limit) throw new BusinessException("该打手当前已有"+used+"个进行中订单，已达最大接单数"+limit+"，无法指派");
    }

    public static int activeOrders(CrossModuleMapper orders, Long playerId) {
        return orders.countActivePlayerOrders(playerId);
    }

    // Existing fulfillment rule: exact equality to the saved order ID, with no restriction when absent.
    // Do not use the level's name, sort order or current sale/enable status to decide eligibility.
    public static <T> void restrictToRequestedLevel(Order order, LambdaQueryWrapper<T> query,
                                                     SFunction<T, Integer> playerLevel) {
        Integer required = order.getRequestedPlayerLevelId();
        query.eq(required != null, playerLevel, required);
    }

    public static void requireRequestedLevel(Order order, Supplier<Integer> currentPlayerLevel) {
        Integer required = order.getRequestedPlayerLevelId();
        if (required != null && !required.equals(currentPlayerLevel.get()))
            throw new BusinessException(403, "该订单仅限所选等级的打手接单");
    }

    public static boolean missingPremiumLevel(Order order) {
        return order.getRequestedPlayerLevelId() == null && order.getPriceIncreaseAmount() != null
                && order.getPriceIncreaseAmount().signum() > 0;
    }

    public static void requireVerifiablePrimary(Order order, Long playerId) {
        if (missingPremiumLevel(order) && (playerId == null || !playerId.equals(order.getDesignatedPlayerId())))
            throw new BusinessException(409, "订单已支付等级溢价但缺少原等级凭证，请核账或发起退款");
    }
}
