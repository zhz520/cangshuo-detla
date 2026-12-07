package com.delta.cs.service;

import com.delta.order.service.OrderTeamShares;
import org.springframework.jdbc.core.JdbcTemplate;
import com.delta.common.order.OrderLifecycleGuard;
import com.delta.common.domain.OrderCapacity;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.common.enums.OrderStatusEnum;
import com.delta.common.event.BusinessEvent;
import com.delta.common.exception.BusinessException;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.common.customer.CsRoutingService;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderPlayer;
import com.delta.order.entity.OrderProgress;
import com.delta.order.entity.OrderRelayRequest;
import com.delta.order.service.OrderPlayerService;
import com.delta.order.service.OrderProgressService;
import com.delta.order.service.OrderRelayRequestService;
import com.delta.order.service.OrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class CsRelayReviewService {
    private final JdbcTemplate jdbc;
    private final com.delta.system.service.SysConfigService config;
    private final OrderRelayRequestService relayRequestService;
    private final OrderService orderService;
    private final OrderPlayerService orderPlayerService;
    private final OrderProgressService orderProgress;
    private final CrossModuleMapper crossModuleMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final CsRoutingService csRouting;

    public Page<OrderRelayRequest> list(PageQuery query, Long taskId, String status) {
        LambdaQueryWrapper<OrderRelayRequest> w = new LambdaQueryWrapper<OrderRelayRequest>()
                .apply("order_id IN (SELECT id FROM `order` WHERE deleted=0)")
                .apply("CS".equals(SecurityUtils.getUserType()),
                        "order_id IN (SELECT id FROM `order` WHERE cs_id = {0} OR cs_id IS NULL)", SecurityUtils.getUserId())
                .eq(taskId != null, OrderRelayRequest::getId, taskId)
                .eq(status != null && !status.isEmpty(), OrderRelayRequest::getStatus, status)
                .orderByDesc(OrderRelayRequest::getCreatedAt);
        Page<OrderRelayRequest> page = relayRequestService.page(new Page<>(query.getPageNum(), query.getPageSize()), w);
        var orderRows = CsRescueReview.listing(orderService, page.getRecords().stream().map(OrderRelayRequest::getOrderId).toList());
        for (OrderRelayRequest r : page.getRecords()) {
            Order order = orderRows.get(r.getOrderId());
            r.setApprovalAvailable(CsRescueReview.canApprove(order, r.getStatus(), r.getOriginalPlayerId()));
            if (order != null) {
                r.setOrderNo(order.getOrderNo());
                r.setProductName(order.getProductName());
                r.setOrderAmount(order.getAmount());
            }
            r.setOriginalPlayerName(crossModuleMapper.selectPlayerNickname(r.getOriginalPlayerId()));
            if (r.getNewPlayerId() != null) {
                r.setNewPlayerName(crossModuleMapper.selectPlayerNickname(r.getNewPlayerId()));
            }
        }
        return page;
    }

    // 在同一事务锁定待审申请和订单，复核原主手、履约与队伍分成，再把订单交新主手确认。
    @Transactional(rollbackFor = Exception.class, isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public R<Void> approve(Long id, Map<String, Long> body) {
        Long actorId = SecurityUtils.getUserId();
        Order order = lockReviewOrder(id, actorId);
        OrderRelayRequest relay = pending(id, order.getId());
        Long newPlayerId = body == null ? null : body.get("newPlayerId");
        if (newPlayerId == null) return R.fail("请选择接力打手");
        if(!"IN_PROGRESS".equals(order.getStatus()))return R.fail(409,"当前订单状态不允许接力");
        if(!relay.getOriginalPlayerId().equals(order.getPlayerId()))return R.fail(409,"订单接单员已变化，请刷新后重试");
        OrderLifecycleGuard.requireFulfillable(jdbc, order.getId());
        OrderLifecycleGuard.requireUnbookedFulfillment(jdbc, order.getId());
        if(newPlayerId.equals(relay.getOriginalPlayerId()))return R.fail(400,"不能选择原接单员接力");
        com.delta.order.service.OrderAssignmentRules.requireVerifiablePrimary(order, newPlayerId);
        if(orderPlayerService.count(new LambdaQueryWrapper<OrderPlayer>().eq(OrderPlayer::getOrderId,order.getId())
                .eq(OrderPlayer::getPlayerId,newPlayerId).and(q -> q.eq(OrderPlayer::getStatus,"ACCEPTED").or()
                        .eq(OrderPlayer::getStatus,"INVITED").and(d->d.isNull(OrderPlayer::getInviteDeadline).or().gt(OrderPlayer::getInviteDeadline,LocalDateTime.now()))))>0)
            return R.fail(409,"新接单员已参与当前订单");
        if(crossModuleMapper.lockActivePlayer(newPlayerId)==null)return R.fail(409,"接力打手当前不在线或不可接单");
        if(order.getRequestedPlayerLevelId()!=null&&!order.getRequestedPlayerLevelId().equals(crossModuleMapper.selectPlayerLevelForUpdate(newPlayerId)))
            return R.fail(403,"接力打手等级不符合订单要求");
        int maxActive=OrderCapacity.limit(crossModuleMapper.selectConfigValue(OrderCapacity.KEY));
        if(crossModuleMapper.countActivePlayerOrders(newPlayerId)>=maxActive)return R.fail(409,"接力打手当前订单已满");
        OrderPlayer originalOp = orderPlayerService.getOne(new LambdaQueryWrapper<OrderPlayer>()
                .eq(OrderPlayer::getOrderId, order.getId())
                .eq(OrderPlayer::getPlayerId, relay.getOriginalPlayerId())
                .eq(OrderPlayer::getRole, "PRIMARY").eq(OrderPlayer::getStatus,"ACCEPTED")
                .last("LIMIT 1 FOR UPDATE"));
        if(originalOp==null)return R.fail(409,"原接单记录已变化，请刷新后重试");
        // 原主手转为交棒分成成员；只取消其发出且尚未接受的队友邀请。
        // Update original player's OrderPlayer role
        originalOp.setRole("RELAY_OUT");
        originalOp.setSplitType(relay.getSplitType());
        originalOp.setSplitAmount(relay.getSplitAmount());
        jdbc.update("UPDATE order_player SET status='CANCELLED',rejected_at=NOW() WHERE order_id=? "
                + "AND role='TEAMMATE' AND status='INVITED' AND invited_by_type='PLAYER' AND invited_by=?",
                order.getId(), relay.getOriginalPlayerId());
        var shares = orderPlayerService.list(new LambdaQueryWrapper<OrderPlayer>()
                .eq(OrderPlayer::getOrderId, order.getId()).in(OrderPlayer::getRole, "TEAMMATE", "RELAY_OUT")
                .and(w -> w.eq(OrderPlayer::getStatus, "ACCEPTED").or()
                        .eq(OrderPlayer::getStatus, "INVITED").and(d -> d.isNull(OrderPlayer::getInviteDeadline)
                                .or().gt(OrderPlayer::getInviteDeadline, LocalDateTime.now()))));
        var nextShares = new java.util.ArrayList<>(shares);
        nextShares.add(originalOp);
        OrderTeamShares.validateNewShares(order, nextShares, config);
        if (!orderPlayerService.updateById(originalOp)) throw new BusinessException(409, "原主打手已变化");

        relay.setStatus("APPROVED");
        relay.setNewPlayerId(newPlayerId);
        relay.setReviewedBy(actorId);
        relay.setReviewedAt(LocalDateTime.now());
        relay.setUpdatedAt(LocalDateTime.now());
        if (!relayRequestService.updateById(relay)) throw new BusinessException(409, "接力申请状态已变化");

        // Set order to ASSIGNED for new player to accept; clear any stale designated player lock so relay player can accept.
        if (!orderService.update(null,new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Order>()
                .eq(Order::getId,order.getId()).set(Order::getPlayerId,newPlayerId)
                .set(Order::getDesignatedPlayerId,null)
                .set(Order::getStatus,OrderStatusEnum.ASSIGNED.name()).set(Order::getAssignTime,LocalDateTime.now())
                .set(Order::getAcceptTime,null).set(Order::getStartTime,null).set(Order::getCompleteTime,null)
                .set(Order::getAutoConfirmDeadline,null).set(Order::getTeammateDeadline,null)
                .set(Order::getUpdatedAt,LocalDateTime.now()))) throw new BusinessException(409, "接力指派未保存");
        recordRelayProgress(order, actorId);

        eventPublisher.publishEvent(new BusinessEvent(this, "RELAY_APPROVED",
                "PLAYER", newPlayerId, order.getId(), "您收到一个接力订单，请尽快接单"));
        eventPublisher.publishEvent(new BusinessEvent(this, "RELAY_APPROVED",
                "PLAYER", relay.getOriginalPlayerId(), order.getId(), "接力申请已通过，新打手已指派"));
        if (order.getUserId() != null)
            eventPublisher.publishEvent(new BusinessEvent(this, "RELAY_APPROVED",
                    "USER", order.getUserId(), order.getId(), "客服已安排接力打手，正在等待新打手接单"));
        return R.ok();
    }

    @Transactional(rollbackFor = Exception.class)
    public R<Void> reject(Long id, Map<String, String> body) {
        Long actorId = SecurityUtils.getUserId();
        Order order = lockReviewOrder(id, actorId);
        OrderRelayRequest relay = pending(id, order.getId());
        String reason=body == null || body.get("reason") == null ? "" : body.get("reason").trim();
        if(reason.length()>500)return R.fail(400,"拒绝原因不能超过500字");
        relay.setStatus("REJECTED");
        relay.setRejectReason(reason);
        relay.setReviewedBy(actorId);
        relay.setReviewedAt(LocalDateTime.now());
        relay.setUpdatedAt(LocalDateTime.now());
        if (!relayRequestService.updateById(relay)) throw new BusinessException(409, "接力申请状态已变化");
        eventPublisher.publishEvent(new BusinessEvent(this, "RELAY_REJECTED",
                "PLAYER", relay.getOriginalPlayerId(), relay.getOrderId(), "接力申请被拒绝"));
        return R.ok();
    }

    private Order lockReviewOrder(Long id, Long actorId) {
        OrderRelayRequest preview = relayRequestService.getById(id);
        if (preview == null) throw new BusinessException(404, "申请不存在");
        return CsRescueReview.lockOrder(orderService, csRouting, preview.getOrderId(), actorId);
    }

    private OrderRelayRequest pending(Long id, Long orderId) {
        OrderRelayRequest relay = relayRequestService.getOne(new LambdaQueryWrapper<OrderRelayRequest>()
                .eq(OrderRelayRequest::getId, id).eq(OrderRelayRequest::getOrderId, orderId).last("FOR UPDATE"));
        if (relay == null || !"PENDING".equals(relay.getStatus())) throw new BusinessException(409, "该申请已变化，请刷新");
        return relay;
    }

    private void recordRelayProgress(Order order, Long actorId) {
        OrderProgress p = new OrderProgress();
        p.setOrderId(order.getId()); p.setType("STATUS_CHANGE");
        p.setFromStatus(order.getStatus()); p.setToStatus("ASSIGNED");
        p.setOperatorType(SecurityUtils.getUserType()); p.setOperatorId(actorId);
        p.setContent("客服同意接力，等待新打手接单" + (order.getDesignatedPlayerId() == null ? "" : "（已解除原指定）"));
        p.setCreatedAt(LocalDateTime.now());
        if (!orderProgress.save(p)) throw new BusinessException(409, "接力进度未保存");
    }
}
