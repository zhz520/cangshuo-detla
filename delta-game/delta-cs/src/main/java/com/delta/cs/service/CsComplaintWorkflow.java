package com.delta.cs.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.domain.R;
import com.delta.common.event.BusinessEvent;
import com.delta.common.exception.BusinessException;
import com.delta.common.order.OrderLifecycleGuard;
import com.delta.common.event.OrderConfirmedEvent;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.common.customer.CsRoutingService;
import com.delta.order.entity.Complaint;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderProgress;
import com.delta.order.service.ComplaintService;
import com.delta.order.service.ComplaintOrderSettlement;
import com.delta.order.service.OrderService;
import com.delta.pay.refund.OrderRefundWorkflowService;
import com.delta.pay.refund.RefundRequest;
import com.delta.order.service.OrderProgressService;
import com.delta.player.entity.Player;
import com.delta.player.service.PlayerService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class CsComplaintWorkflow {
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final ComplaintService complaintService;
    private final OrderService orderService;
    private final OrderProgressService orderProgressService;
    private final OrderRefundWorkflowService refunds;
    private final com.delta.common.security.service.StaffPermissions staffPermissions;
    private final PlayerService playerService;
    private final ApplicationEventPublisher eventPublisher;
    private final CsRoutingService csRouting;
    private final com.delta.order.service.ComplaintAttachmentService complaintAttachments;

    // 先锁订单，再锁其投诉，用同一订单行串行化投诉处理与履约、退款的状态检查。
    private Complaint lockComplaintOrderFirst(Long id) {
        var ids = jdbc.queryForList("SELECT order_id FROM complaint WHERE id=?", Long.class, id);
        if (ids.isEmpty()) return null;
        OrderLifecycleGuard.lockOrder(jdbc, ids.get(0));
        return complaintService.getOne(new LambdaQueryWrapper<Complaint>().eq(Complaint::getId, id)
                .eq(Complaint::getOrderId, ids.get(0)).last("FOR UPDATE"));
    }

    // 锁单后检查客服归属、用户归属及互斥的退款和未结投诉，再绑定附件、建单并标记争议。
    @Transactional(rollbackFor = Exception.class)
    public R<Void> create(Complaint complaint) {
        if(complaint==null) return R.fail(400,"投诉内容不能为空");
        // 1. 校验订单存在
        Order order = orderService.getOne(new LambdaQueryWrapper<Order>().eq(Order::getId, complaint.getOrderId()).last("FOR UPDATE"));
        if (order == null) return R.fail("订单不存在");
        csRouting.assertCsCanHandleOrder(order.getId(), SecurityUtils.getUserId());
        // 2. 校验用户ID与订单匹配
        if (!order.getUserId().equals(complaint.getUserId())) return R.fail("用户ID与订单不匹配");
        if (OrderLifecycleGuard.hasBlockingRefund(jdbc, order.getId()))
            return R.fail(409, "订单已有关联退款，不能发起投诉");
        // 3. 校验是否已有进行中的投诉
        if (OrderLifecycleGuard.hasOpenComplaint(jdbc, order.getId())) return R.fail("该订单已有进行中的投诉");
        if(!java.util.Set.of("服务态度","服务质量","代练质量","账号安全","违规操作","其他").contains(complaint.getType()))
            return R.fail(400,"投诉类型不正确");
        String content=complaint.getContent()==null?"":complaint.getContent().trim();
        if(content.isEmpty()||content.length()>2000) return R.fail(400,"投诉内容须为1至2000字");
        if(complaint.getExpectedResult()!=null&&(complaint.getExpectedResult().length()>50||!java.util.Set.of("退款","重新服务","赔偿","道歉").contains(complaint.getExpectedResult())))
            return R.fail(400,"期望结果不正确");
        if(!java.util.Set.of("IN_PROGRESS","COMPLETED","CONFIRMED").contains(order.getStatus()))
            return R.fail(400,"当前订单状态不允许投诉");
        // 4. 创建投诉，只复制允许由客服填写的字段
        Complaint created=new Complaint();created.setOrderId(order.getId());created.setUserId(order.getUserId());
        created.setPlayerId(order.getPlayerId());created.setType(complaint.getType());created.setContent(content);
        created.setImages(complaintAttachments.bindToStaffCreatedComplaint(order.getId(),
                complaint.getAttachmentIds(), complaint.getImages()));created.setExpectedResult(complaint.getExpectedResult());
        created.setStatus("PENDING");created.setCreatedAt(LocalDateTime.now());
        complaintService.save(created);
        // 5. 更新订单状态为 DISPUTED（如果订单状态允许）
        orderService.disputeOrder(order.getId());
        eventPublisher.publishEvent(new BusinessEvent(this, "NEW_COMPLAINT", "CS",
                SecurityUtils.getUserId(), order.getId(), "客服已代客户创建投诉工单，等待受理"));
        return R.ok();
    }

    @Transactional(rollbackFor = Exception.class)
    public R<Void> process(Long id) {
        Complaint c = lockComplaintOrderFirst(id);
        if (c == null) return R.fail("投诉不存在");
        csRouting.assertCsCanHandleOrder(c.getOrderId(), SecurityUtils.getUserId());
        if (!java.util.Set.of("PENDING","APPEALING").contains(c.getStatus())) return R.fail("只有待处理或申诉中的投诉可以受理");
        c.setStatus("PROCESSING");
        if (c.getCsReadAt() == null) c.setCsReadAt(LocalDateTime.now());
        complaintService.updateById(c);
        return R.ok();
    }

    // 仲裁在争议订单上执行，退款及冻结另校验权限；退款分支先建审批单，投诉保持处理中。
    @Transactional(rollbackFor = Exception.class)
    public R<Void> resolve(Long id, Complaint complaint) {
        Complaint c = lockComplaintOrderFirst(id);
        if (c == null) return R.fail("投诉不存在");
        csRouting.assertCsCanHandleOrder(c.getOrderId(), SecurityUtils.getUserId());
        if(!java.util.Set.of("PENDING","PROCESSING","APPEALING").contains(c.getStatus())) return R.fail(409,"投诉已处理");
        if(!java.util.Set.of("FULL_REFUND","PARTIAL_REFUND","REJECT","REDO").contains(complaint.getResult()==null?"":complaint.getResult())) return R.fail(400,"处理结果无效");
        if(java.util.Set.of("FULL_REFUND","PARTIAL_REFUND").contains(complaint.getResult()))staffPermissions.require("order.refund");
        String penalty = complaint.getPlayerPenalty();
        if (penalty != null && !penalty.isBlank()
                && !java.util.Set.of("NONE", "WARNING", "FREEZE").contains(penalty)) {
            return R.fail(400, "打手处罚类型无效");
        }
        if ("FREEZE".equals(penalty)) staffPermissions.require("player.manage");
        String resultReason=complaint.getResultReason()==null?"":complaint.getResultReason().trim();
        if(resultReason.length()>500) return R.fail(400,"处理说明不能超过500字");
        if("PARTIAL_REFUND".equals(complaint.getResult())){
            try{com.delta.common.utils.Money.positive(complaint.getRefundAmount());}
            catch(BusinessException error){return R.fail(error.getCode(),error.getMessage());}
        }
        Long operatorId = SecurityUtils.getUserId();
        Order order = orderService.getOne(new LambdaQueryWrapper<Order>().eq(Order::getId, c.getOrderId()).last("FOR UPDATE"));
        if (order == null) return R.fail(404,"订单不存在");
        if (OrderLifecycleGuard.hasBlockingRefund(jdbc, order.getId()))
            return R.fail(409, "订单已有关联退款，请先核对退款结果");
        if (!"DISPUTED".equals(order.getStatus()))
            return R.fail(409, "订单不在争议处理中，不能仲裁");
        boolean settled = ("REDO".equals(complaint.getResult()) || "REJECT".equals(complaint.getResult()))
                && ComplaintOrderSettlement.isSettled(jdbc, order);
        if ("REDO".equals(complaint.getResult()) && settled)
            return R.fail(409, "已结算订单不可重新履约");
        RefundRequest refundRequest = null;
        if (java.util.Set.of("FULL_REFUND","PARTIAL_REFUND").contains(complaint.getResult())) {
            BigDecimal amount = "FULL_REFUND".equals(complaint.getResult())
                    ? order.getAmount() : complaint.getRefundAmount();
            try {
                refundRequest = refunds.createReviewedForComplaint(order.getId(), operatorId, amount,
                        "投诉仲裁申请退款：" + resultReason, c.getId());
            } catch (BusinessException error) {
                return R.fail(error.getCode(), error.getMessage());
            }
        }

        c.setResult(complaint.getResult());
        c.setRefundAmount(complaint.getRefundAmount());
        c.setResultReason(resultReason);
        c.setPlayerPenalty(complaint.getPlayerPenalty());
        c.setOperatorId(operatorId);
        c.setResolvedAt(refundRequest == null ? LocalDateTime.now() : null);
        c.setStatus(refundRequest == null ? "RESOLVED" : "PROCESSING");
        if (!complaintService.updateById(c))
            throw new BusinessException(409, "投诉状态已变化");

        // 更新订单仲裁状态
        orderService.arbitrateOrder(c.getOrderId(), complaint.getResult(), operatorId);

        // 根据仲裁结果分支处理
        String result = complaint.getResult();
        switch (result != null ? result : "") {
            case "FULL_REFUND" -> {
                notifyStatus(order, c, "COMPLAINT_REFUND_PENDING",
                        "全额退款申请已提交审批", "订单仲裁结果：全额退款待审批");
            }
            case "PARTIAL_REFUND" -> {
                notifyStatus(order, c, "COMPLAINT_REFUND_PENDING", "部分退款申请已提交审批",
                        "订单仲裁结果：部分退款 " + complaint.getRefundAmount() + " 元待审批");
            }
            case "REJECT" -> {
                if (jdbc.update("UPDATE `order` SET status='CONFIRMED',confirm_time=COALESCE(confirm_time,CURRENT_TIMESTAMP),"
                        + "updated_at=CURRENT_TIMESTAMP WHERE id=? AND status='ARBITRATED'", order.getId()) != 1)
                    throw new BusinessException(409, "订单不在仲裁状态");
                addProgress(order.getId(), "ARBITRATED", "CONFIRMED", "CS", operatorId, "仲裁驳回投诉，订单正常确认");
                if (!settled) eventPublisher.publishEvent(new OrderConfirmedEvent(this, order.getId(), "CS"));
                notifyBoth(order, c, "投诉已驳回，原因：" + resultReason,
                        "投诉已驳回，订单正常结算");
            }
            case "REDO" -> {
                if (jdbc.update("UPDATE `order` SET status='ACCEPTED',start_time=NULL,complete_time=NULL,"
                        + "auto_confirm_deadline=NULL,confirm_time=NULL,updated_at=CURRENT_TIMESTAMP "
                        + "WHERE id=? AND status='ARBITRATED'", order.getId()) != 1)
                    throw new BusinessException(409, "订单不在仲裁状态");
                addProgress(order.getId(), "ARBITRATED", "ACCEPTED", "CS", operatorId, "仲裁要求重新服务");
                notifyBoth(order, c, "仲裁结果：打手将重新为您提供服务",
                        "订单仲裁结果：需重新提供服务");
            }
            default -> log.warn("未知仲裁结果类型");
        }

        // 处罚打手
        if (complaint.getPlayerPenalty() != null && !"NONE".equals(complaint.getPlayerPenalty())) {
            handlePlayerPenalty(c.getOrderId(), complaint.getPlayerPenalty());
        }

        return R.ok();
    }

    private void notifyBoth(Order order, Complaint c, String userMsg, String playerMsg) {
        notifyStatus(order, c, "COMPLAINT_RESOLVED", userMsg, playerMsg);
    }

    private void notifyStatus(Order order, Complaint c, String eventType, String userMsg, String playerMsg) {
        if (order != null) {
            eventPublisher.publishEvent(new BusinessEvent(this, eventType,
                    "USER", order.getUserId(), c.getOrderId(), userMsg));
            if (order.getPlayerId() != null) {
                eventPublisher.publishEvent(new BusinessEvent(this, eventType,
                        "PLAYER", order.getPlayerId(), c.getOrderId(), playerMsg));
            }
        }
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

    private void handlePlayerPenalty(Long orderId, String penalty) {
        Order order = orderService.getById(orderId);
        if (order == null || order.getPlayerId() == null) return;
        if ("FREEZE".equals(penalty)) {
            Player player = playerService.getOne(new LambdaQueryWrapper<Player>()
                    .eq(Player::getId, order.getPlayerId()).last("FOR UPDATE"));
            if (player != null) {
                player.setStatus("FROZEN");
                player.setIsOnline(0);
                playerService.updateById(player);
                log.info("打手{}已被冻结，关联订单{}", order.getPlayerId(), orderId);
            }
        }
    }
}
