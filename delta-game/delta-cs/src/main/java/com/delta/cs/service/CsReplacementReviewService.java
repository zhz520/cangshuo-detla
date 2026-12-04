package com.delta.cs.service;

import org.springframework.jdbc.core.JdbcTemplate;
import com.delta.common.order.OrderLifecycleGuard;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.common.event.BusinessEvent;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.common.customer.CsRoutingService;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderPlayer;
import com.delta.order.entity.OrderProgress;
import com.delta.order.entity.PlayerReplaceRequest;
import com.delta.order.service.OrderPlayerService;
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
                .apply("order_id IN (SELECT id FROM `order` WHERE cs_id = {0} OR cs_id IS NULL)", SecurityUtils.getUserId())
                .eq(taskId != null, PlayerReplaceRequest::getId, taskId)
                .eq(status != null && !status.isEmpty(), PlayerReplaceRequest::getStatus, status)
                .orderByDesc(PlayerReplaceRequest::getCreatedAt);
        Page<PlayerReplaceRequest> page = replaceRequestService.page(
                new Page<>(query.getPageNum(), query.getPageSize()), w);
        // 填充展示字段
        for (PlayerReplaceRequest r : page.getRecords()) {
            Order order = orderService.getById(r.getOrderId());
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

    // 同意换人是撤下当前在队人员并重回待指派，不直接指定接手打手。
    @Transactional(rollbackFor = Exception.class)
    public R<Void> approve(Long id, java.util.Map<String, String> body) {
        PlayerReplaceRequest req = replaceRequestService.getOne(new LambdaQueryWrapper<PlayerReplaceRequest>()
                .eq(PlayerReplaceRequest::getId,id).last("FOR UPDATE"));
        if (req == null) return R.fail("申请不存在");
        if (!"PENDING".equals(req.getStatus())) return R.fail("该申请已处理");
        Long operatorId = SecurityUtils.getUserId();

        Order order = orderService.getOne(new LambdaQueryWrapper<Order>()
                .eq(Order::getId, req.getOrderId()).last("FOR UPDATE"));
        if (order == null) return R.fail("订单不存在");
        csRouting.assertCsCanHandleOrder(order.getId(), operatorId);
        if (!"IN_PROGRESS".equals(order.getStatus())) return R.fail(409,"订单状态已变化，不能换人");
        if (!java.util.Objects.equals(req.getOldPlayerId(), order.getPlayerId())) return R.fail(409,"原打手已变化，请重新申请");
        OrderLifecycleGuard.requireFulfillable(jdbc, order.getId());
        String remark=body==null?null:body.get("remark");
        if(remark!=null&&remark.length()>500)return R.fail(400,"处理备注不能超过500字");

        Long oldPlayerId = order.getPlayerId();

        // 1. 仅替换在队成员；已交棒的接力分成仍须结算
        List<OrderPlayer> allPlayers = orderPlayerService.list(new LambdaQueryWrapper<OrderPlayer>()
                .eq(OrderPlayer::getOrderId, order.getId())
                .in(OrderPlayer::getRole, "PRIMARY", "TEAMMATE")
                .in(OrderPlayer::getStatus, "ACCEPTED", "INVITED"));
        for (OrderPlayer op : allPlayers) {
            op.setStatus("REPLACED");
            orderPlayerService.updateById(op);
        }

        // 2. 清除订单打手信息和指定打手信息，回到 PAID 状态（使用显式更新，确保字段被置空）
        String fromStatus = order.getStatus();
        orderService.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Order>()
                .eq(Order::getId, order.getId())
                .set(Order::getPlayerId, null)
                .set(Order::getAssignTime, null)
                .set(Order::getAcceptTime, null)
                .set(Order::getStartTime, null)
                .set(Order::getTeammateDeadline, null)
                .set(Order::getDesignatedPlayerId, null)
                .set(Order::getStatus, "PAID")
                .set(Order::getUpdatedAt, LocalDateTime.now()));

        // 3. 进度记录
        OrderProgress progress = new OrderProgress();
        progress.setOrderId(order.getId());
        progress.setType("STATUS_CHANGE");
        progress.setFromStatus(fromStatus);
        progress.setToStatus("PAID");
        progress.setOperatorType("CS");
        progress.setOperatorId(operatorId);
        progress.setContent("客服同意换人，订单等待重新指派");
        progress.setCreatedAt(LocalDateTime.now());
        orderProgressService.save(progress);

        // 4. 更新申请状态
        req.setStatus("APPROVED");
        req.setOperatorId(operatorId);
        req.setOperatorRemark(remark);
        req.setProcessedAt(LocalDateTime.now());
        replaceRequestService.updateById(req);

        // 5. 通知旧打手
        if (oldPlayerId != null) {
            eventPublisher.publishEvent(new BusinessEvent(this, "PLAYER_REPLACED",
                    "PLAYER", oldPlayerId, order.getId(), "您已被更换，订单将由其他打手接手"));
        }
        // 6. 通知用户
        eventPublisher.publishEvent(new BusinessEvent(this, "REPLACE_APPROVED",
                "USER", order.getUserId(), order.getId(), "您的换人申请已通过，正在重新指派打手"));

        log.info("换人通过: orderId={}, 旧打手={}, 操作人={}", order.getId(), oldPlayerId, operatorId);
        return R.ok();
    }

    @Transactional(rollbackFor = Exception.class)
    public R<Void> reject(Long id, java.util.Map<String, String> body) {
        PlayerReplaceRequest req = replaceRequestService.getOne(new LambdaQueryWrapper<PlayerReplaceRequest>()
                .eq(PlayerReplaceRequest::getId,id).last("FOR UPDATE"));
        if (req == null) return R.fail("申请不存在");
        csRouting.assertCsCanHandleOrder(req.getOrderId(), SecurityUtils.getUserId());
        if (!"PENDING".equals(req.getStatus())) return R.fail("该申请已处理");
        String remark = body == null ? null : body.get("remark");
        if(remark!=null&&remark.length()>500)return R.fail(400,"处理备注不能超过500字");

        req.setStatus("REJECTED");
        req.setOperatorId(SecurityUtils.getUserId());
        req.setOperatorRemark(remark);
        req.setProcessedAt(LocalDateTime.now());
        replaceRequestService.updateById(req);

        // 通知用户
        eventPublisher.publishEvent(new BusinessEvent(this, "REPLACE_REJECTED",
                "USER", req.getUserId(), req.getOrderId(),
                "您的换人申请被拒绝" + (remark != null && !remark.isEmpty() ? "：" + remark : "")));
        return R.ok();
    }
}
