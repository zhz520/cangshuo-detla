package com.delta.order.service;

import com.delta.common.customer.CsRoutingService;
import com.delta.common.event.BusinessEvent;
import com.delta.common.exception.BusinessException;
import com.delta.common.order.OrderLifecycleGuard;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderProgress;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.stream.Stream;

/** Staff release when no replacement is available. No financial or customer ownership write. */
@Service
@RequiredArgsConstructor
public class StaffOrderDispatch {
    private final OrderService orders;
    private final OrderPlayerService players;
    private final OrderProgressService progress;
    private final CsRoutingService routing;
    private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher events;

    public record Release(Long expectedPlayerId, Long expectedDesignatedPlayerId, String reason) {}

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void release(Long id, String type, Long actor, Release input) {
        if (actor == null || !("ADMIN".equals(type) || "CS".equals(type)))
            throw new BusinessException(403, "仅有权限的工作人员可撤回指派");
        Order order = orders.getById(id);
        if (order == null || Integer.valueOf(1).equals(order.getArchived())) throw new BusinessException(404, "订单不存在");
        if ("CS".equals(type)) routing.assertCsCanWriteLockedOrder(id, actor);
        OrderAssignmentRules.requireAssignable(order);
        if (order.getPlayerId() == null && order.getDesignatedPlayerId() == null
                || order.getAcceptTime() != null || order.getStartTime() != null)
            throw new BusinessException(409, "当前没有可撤回的未接指派");
        if (input == null || !Objects.equals(input.expectedPlayerId(), order.getPlayerId())
                || !Objects.equals(input.expectedDesignatedPlayerId(), order.getDesignatedPlayerId()))
            throw new BusinessException(409, "订单指派已变化，请刷新");
        OrderAssignmentRules.requireVerifiablePrimary(order, null);
        String reason = input.reason() == null ? "" : input.reason().strip();
        if (reason.isBlank() || reason.length() > 200) throw new BusinessException(400, "请填写不超过 200 字的原因");
        OrderLifecycleGuard.requireFulfillable(jdbc, id);
        OrderLifecycleGuard.requireUnbookedFulfillment(jdbc, id);
        var now = LocalDateTime.now();
        OrderDispatchRelease.release(orders, players, order, now);
        OrderProgress row = new OrderProgress();
        row.setOrderId(id); row.setType("STATUS_CHANGE");
        row.setFromStatus(order.getStatus()); row.setToStatus("PAID");
        row.setOperatorType(type); row.setOperatorId(actor);
        row.setContent("后台撤回指派并放回接单池：" + reason); row.setCreatedAt(now);
        if (!progress.save(row)) throw new BusinessException(409, "撤回进度未保存");
        Stream.of(order.getPlayerId(), order.getDesignatedPlayerId()).filter(Objects::nonNull).distinct()
                .forEach(playerId -> events.publishEvent(new BusinessEvent(this, "ORDER_REASSIGNED", "PLAYER",
                        playerId, id, "平台已撤回原指派，订单不再保留给您")));
        if (order.getUserId() != null)
            events.publishEvent(new BusinessEvent(this, "ORDER_REASSIGNED", "USER", order.getUserId(),
                    id, "原指派已撤回，订单正在等待其他打手接单"));
    }
}
