package com.delta.cs.service;

import org.springframework.jdbc.core.JdbcTemplate;
import com.delta.common.order.OrderLifecycleGuard;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.common.event.BusinessEvent;
import com.delta.common.exception.BusinessException;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.common.customer.CsRoutingService;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderPlayer;
import com.delta.order.entity.OrderProgress;
import com.delta.order.entity.PlayerReplaceRequest;
import com.delta.order.service.OrderPlayerService;
import com.delta.order.service.OrderDispatchRelease;
import com.delta.order.service.OrderProgressService;
import com.delta.order.service.OrderService;
import com.delta.order.service.PlayerReplaceRequestService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class CsReplacementReviewService {
    private final JdbcTemplate jdbc;
    private final PlayerReplaceRequestService replaceRequestService;
    private final OrderService orderService;
    private final OrderPlayerService orderPlayerService;
    private final OrderProgressService orderProgressService;
    private final ApplicationEventPublisher eventPublisher;
    private final CrossModuleMapper crossModuleMapper;
    private final CsRoutingService csRouting;

    public Page<PlayerReplaceRequest> list(PageQuery query, Long taskId, String status) {
        LambdaQueryWrapper<PlayerReplaceRequest> w = new LambdaQueryWrapper<PlayerReplaceRequest>()
                .apply("order_id IN (SELECT id FROM `order` WHERE deleted=0)")
                .apply("CS".equals(SecurityUtils.getUserType()),
                        "order_id IN (SELECT id FROM `order` WHERE cs_id = {0} OR cs_id IS NULL)", SecurityUtils.getUserId())
                .eq(taskId != null, PlayerReplaceRequest::getId, taskId)
                .eq(status != null && !status.isEmpty(), PlayerReplaceRequest::getStatus, status)
                .orderByDesc(PlayerReplaceRequest::getCreatedAt);
        Page<PlayerReplaceRequest> page = replaceRequestService.page(
                new Page<>(query.getPageNum(), query.getPageSize()), w);
        // 填充展示字段
        var orderRows = CsRescueReview.listing(orderService, page.getRecords().stream().map(PlayerReplaceRequest::getOrderId).toList());
        for (PlayerReplaceRequest r : page.getRecords()) {
            Order order = orderRows.get(r.getOrderId());
            r.setApprovalAvailable(CsRescueReview.canApprove(order, r.getStatus(), r.getOldPlayerId()));
            if (order != null) {
                r.setOrderNo(order.getOrderNo());
                r.setProductName(order.getProductName());
            }
            r.setUserNickname(crossModuleMapper.selectUserNickname(r.getUserId()));
            if (r.getOldPlayerId() != null) {
                r.setPlayerNickname(crossModuleMapper.selectPlayerNickname(r.getOldPlayerId()));
            }
        }
        return page;
    }

    public record Approval(String remark, Long newPlayerId) {}

    // 同意换人和可选指派使用同一个订单锁与事务。目标失效时保留原订单与申请，不短暂开放抢单。
    @Transactional(rollbackFor = Exception.class, isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public R<Void> approve(Long id, Approval body) {
        Long operatorId = SecurityUtils.getUserId();
        Order order = lockReviewOrder(id, operatorId);
        PlayerReplaceRequest req = pending(id, order.getId());
        if (!"IN_PROGRESS".equals(order.getStatus())) return R.fail(409,"订单状态已变化，不能换人");
        if (!java.util.Objects.equals(req.getOldPlayerId(), order.getPlayerId())) return R.fail(409,"原打手已变化，请重新申请");
        OrderLifecycleGuard.requireFulfillable(jdbc, order.getId());
        OrderLifecycleGuard.requireUnbookedFulfillment(jdbc, order.getId());
        String remark=body==null?null:body.remark();
        if(remark!=null&&remark.length()>500)return R.fail(400,"处理备注不能超过500字");

        Long oldPlayerId = order.getPlayerId();
        Long next = body == null ? null : body.newPlayerId();
        if (next != null && (next <= 0 || next.equals(oldPlayerId) || next.equals(order.getDesignatedPlayerId())))
            return R.fail(400, "请选择不同的接手打手");
        com.delta.order.service.OrderAssignmentRules.requireVerifiablePrimary(order, next);

        // 1. 仅替换在队成员；已交棒的接力分成仍须结算
        List<OrderPlayer> allPlayers = orderPlayerService.list(new LambdaQueryWrapper<OrderPlayer>()
                .eq(OrderPlayer::getOrderId, order.getId())
                .in(OrderPlayer::getRole, "PRIMARY", "TEAMMATE")
                .in(OrderPlayer::getStatus, "ACCEPTED", "INVITED"));
        for (OrderPlayer op : allPlayers) {
            op.setStatus("INVITED".equals(op.getStatus()) ? "CANCELLED" : "REPLACED");
            op.setRejectedAt(LocalDateTime.now());
            if (!orderPlayerService.updateById(op)) throw new BusinessException(409, "队伍已变化");
        }
        OrderDispatchRelease.rememberFormer(orderPlayerService, order.getId(), oldPlayerId, LocalDateTime.now());
        if (!java.util.Objects.equals(oldPlayerId, order.getDesignatedPlayerId()))
            OrderDispatchRelease.rememberFormer(orderPlayerService, order.getId(), order.getDesignatedPlayerId(), LocalDateTime.now());

        // 2. 清除订单打手信息和指定打手信息，回到 PAID 状态（使用显式更新，确保字段被置空）
        String fromStatus = order.getStatus();
        if (!orderService.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Order>()
                .eq(Order::getId, order.getId())
                .set(Order::getPlayerId, null)
                .set(Order::getAssignTime, null)
                .set(Order::getAcceptTime, null)
                .set(Order::getStartTime, null)
                .set(Order::getTeammateDeadline, null)
                .set(Order::getDesignatedPlayerId, null)
                .set(Order::getStatus, "PAID")
                .set(Order::getUpdatedAt, LocalDateTime.now()))) throw new BusinessException(409, "订单释放未保存");

        // 3. 进度记录
        OrderProgress progress = new OrderProgress();
        progress.setOrderId(order.getId());
        progress.setType("STATUS_CHANGE");
        progress.setFromStatus(fromStatus);
        progress.setToStatus("PAID");
        progress.setOperatorType(SecurityUtils.getUserType());
        progress.setOperatorId(operatorId);
        progress.setContent("客服同意换人" + (next == null ? "，订单已放回接单池" : "，转交新的打手")
                + (order.getDesignatedPlayerId() == null ? "" : "（已解除原指定）"));
        progress.setCreatedAt(LocalDateTime.now());
        if (!orderProgressService.save(progress)) throw new BusinessException(409, "换人进度未保存");
        if (next != null) orderService.assignOrder(order.getId(), next, SecurityUtils.getUserType(), operatorId);

        // 4. 更新申请状态
        req.setStatus("APPROVED");
        req.setOperatorId(operatorId);
        req.setOperatorRemark(remark);
        req.setProcessedAt(LocalDateTime.now());
        if (!replaceRequestService.updateById(req)) throw new BusinessException(409, "换人申请状态已变化");

        // 5. 通知旧打手
        if (oldPlayerId != null) {
            eventPublisher.publishEvent(new BusinessEvent(this, "PLAYER_REPLACED",
                    "PLAYER", oldPlayerId, order.getId(), "您已被更换，订单将由其他打手接手"));
        }
        if (order.getDesignatedPlayerId() != null && !java.util.Objects.equals(oldPlayerId, order.getDesignatedPlayerId()))
            eventPublisher.publishEvent(new BusinessEvent(this, "PLAYER_REPLACED",
                    "PLAYER", order.getDesignatedPlayerId(), order.getId(), "客户指定订单已解除原指派"));
        // 6. 通知用户
        eventPublisher.publishEvent(new BusinessEvent(this, "REPLACE_APPROVED",
                "USER", order.getUserId(), order.getId(), next == null ? "您的换人申请已通过，正在重新指派打手"
                        : "您的换人申请已通过，已重新指派打手"));

        log.info("换人通过: orderId={}, 旧打手={}, 操作人={}", order.getId(), oldPlayerId, operatorId);
        return R.ok();
    }

    @Transactional(rollbackFor = Exception.class)
    public R<Void> reject(Long id, java.util.Map<String, String> body) {
        Long operatorId = SecurityUtils.getUserId();
        Order order = lockReviewOrder(id, operatorId);
        PlayerReplaceRequest req = pending(id, order.getId());
        String remark = body == null ? null : body.get("remark");
        if(remark!=null&&remark.length()>500)return R.fail(400,"处理备注不能超过500字");

        req.setStatus("REJECTED");
        req.setOperatorId(operatorId);
        req.setOperatorRemark(remark);
        req.setProcessedAt(LocalDateTime.now());
        if (!replaceRequestService.updateById(req)) throw new BusinessException(409, "换人申请状态已变化");

        // 通知用户
        eventPublisher.publishEvent(new BusinessEvent(this, "REPLACE_REJECTED",
                "USER", req.getUserId(), req.getOrderId(),
                "您的换人申请被拒绝" + (remark != null && !remark.isEmpty() ? "：" + remark : "")));
        return R.ok();
    }

    private Order lockReviewOrder(Long id, Long operatorId) {
        PlayerReplaceRequest preview = replaceRequestService.getById(id);
        if (preview == null) throw new BusinessException(404, "申请不存在");
        return CsRescueReview.lockOrder(orderService, csRouting, preview.getOrderId(), operatorId);
    }

    private PlayerReplaceRequest pending(Long id, Long orderId) {
        PlayerReplaceRequest req = replaceRequestService.getOne(new LambdaQueryWrapper<PlayerReplaceRequest>()
                .eq(PlayerReplaceRequest::getId, id).eq(PlayerReplaceRequest::getOrderId, orderId).last("FOR UPDATE"));
        if (req == null || !"PENDING".equals(req.getStatus())) throw new BusinessException(409, "该申请已变化，请刷新");
        return req;
    }
}
