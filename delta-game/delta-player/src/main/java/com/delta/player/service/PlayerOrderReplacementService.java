package com.delta.player.service;

import org.springframework.jdbc.core.JdbcTemplate;
import com.delta.common.order.OrderLifecycleGuard;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.domain.R;
import com.delta.common.exception.BusinessException;
import com.delta.common.event.BusinessEvent;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderPlayer;
import com.delta.order.entity.OrderProgress;
import com.delta.order.service.OrderPlayerService;
import com.delta.order.service.OrderProgressService;
import com.delta.order.service.OrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class PlayerOrderReplacementService {
    private final JdbcTemplate jdbc;
    private final OrderService orderService;
    private final OrderPlayerService orderPlayerService;
    private final OrderProgressService orderProgressService;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional(rollbackFor = Exception.class)
    public R<Void> returnToHall(Long orderId) {
        Long playerId = SecurityUtils.getUserId();
        Order order = orderService.getById(orderId);
        if (order == null) return R.fail("订单不存在");
        if (!"IN_PROGRESS".equals(order.getStatus())) return R.fail("当前状态不允许换人");
        if (!playerId.equals(order.getPlayerId())) return R.fail("只有主接单员可以操作");
        OrderLifecycleGuard.requireFulfillable(jdbc, orderId);
        OrderLifecycleGuard.requireUnbookedFulfillment(jdbc, orderId);
        // 清除主接单员，订单回到 PAID 等待重新接单（使用显式更新，确保字段被置空）
        if (!orderService.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Order>()
                .eq(Order::getId, orderId)
                .set(Order::getPlayerId, null)
                .set(Order::getDesignatedPlayerId, null)
                .set(Order::getAssignTime, null)
                .set(Order::getAcceptTime, null)
                .set(Order::getStartTime, null)
                .set(Order::getTeammateDeadline, null)
                .set(Order::getStatus, "PAID")
                .set(Order::getUpdatedAt, LocalDateTime.now()))) throw new BusinessException(409, "订单释放未保存");
        // 当前参与者释放；已交棒的 RELAY_OUT 仍保留分成。
        markAllPlayersReplaced(orderId);
        addProgress(orderId, "PLAYER_REPLACED", "PLAYER", playerId, "接单员主动退出，订单回到接单大厅");
        // 通知用户：订单回到接单大厅
        eventPublisher.publishEvent(new BusinessEvent(this, "ORDER_BACK_TO_HALL",
                "USER", order.getUserId(), orderId, "接单员已退出，您的订单已重新回到接单大厅等待新的接单员"));
        return R.ok();
    }

    private void markAllPlayersReplaced(Long orderId) {
        List<OrderPlayer> all = orderPlayerService.list(new LambdaQueryWrapper<OrderPlayer>()
                .eq(OrderPlayer::getOrderId, orderId)
                .in(OrderPlayer::getRole, "PRIMARY", "TEAMMATE")
                .in(OrderPlayer::getStatus, "INVITED", "ACCEPTED"));
        for (OrderPlayer op : all) {
            op.setStatus("INVITED".equals(op.getStatus()) ? "CANCELLED" : "REPLACED");
            op.setRejectedAt(LocalDateTime.now());
            if (!orderPlayerService.updateById(op)) throw new BusinessException(409, "队伍已变化");
        }
    }

    private void addProgress(Long orderId, String type, String operatorType, Long operatorId, String content) {
        OrderProgress progress = new OrderProgress();
        progress.setOrderId(orderId);
        progress.setType(type);
        progress.setOperatorType(operatorType);
        progress.setOperatorId(operatorId);
        progress.setContent(content);
        progress.setCreatedAt(LocalDateTime.now());
        orderProgressService.save(progress);
    }
}
