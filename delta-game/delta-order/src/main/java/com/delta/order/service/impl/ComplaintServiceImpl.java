package com.delta.order.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.delta.common.domain.PageQuery;
import com.delta.common.event.BusinessEvent;
import com.delta.common.order.OrderLifecycleGuard;
import com.delta.common.exception.BusinessException;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.order.dto.ComplaintDetailVO;
import com.delta.order.entity.Complaint;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderProgress;
import com.delta.order.mapper.ComplaintMapper;
import com.delta.order.service.ComplaintAttachmentService;
import com.delta.order.service.ComplaintService;
import com.delta.order.service.ComplaintOrderSettlement;
import com.delta.order.service.OrderProgressService;
import com.delta.order.service.OrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ComplaintServiceImpl extends ServiceImpl<ComplaintMapper, Complaint> implements ComplaintService {
    private final OrderService orderService;
    private final JdbcTemplate jdbc;
    private final OrderProgressService orderProgressService;
    private final CrossModuleMapper crossModuleMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final ComplaintAttachmentService attachmentService;

    @Override
    public boolean canAccessOrder(Long orderId, Long actorId, String actorType) {
        if (orderId == null || actorId == null) return false;
        Order order = orderService.getById(orderId);
        return canAccessUser(actorId, actorType, order == null ? null : order.getUserId());
    }

    @Override
    public boolean canAccessUser(Long actorId, String actorType, Long ownerUserId) {
        if (actorId == null || ownerUserId == null) return false;
        return actorId.equals(ownerUserId)
                || ("USER".equals(actorType)
                    && crossModuleMapper.countGuestLink(actorId, ownerUserId) > 0);
    }

    @Override
    public List<Long> ownerScope(Long actorId, String actorType) {
        List<Long> owners = new ArrayList<>();
        owners.add(actorId);
        if ("USER".equals(actorType)) {
            owners.addAll(crossModuleMapper.selectLinkedGuestUserIds(actorId));
        }
        return owners;
    }

    @Override
    public Page<Complaint> pageForOwners(PageQuery query, Collection<Long> ownerIds) {
        return page(new Page<>(query.getPageNum(), query.getPageSize()),
                new LambdaQueryWrapper<Complaint>()
                        .in(Complaint::getUserId, ownerIds)
                        .orderByDesc(Complaint::getCreatedAt));
    }

    @Override
    public ComplaintDetailVO getDetail(Complaint complaint) {
        Order order = orderService.getById(complaint.getOrderId());
        ComplaintDetailVO vo = new ComplaintDetailVO();
        vo.setComplaint(complaint);
        vo.setOrder(order);
        vo.setAttachments(attachmentService.views(complaint.getImages(), complaint.getOrderId()));
        vo.setAppealAttachments(attachmentService.views(complaint.getAppealImages(), complaint.getOrderId()));

        if (order != null) {
            vo.setUserNickname(crossModuleMapper.selectUserNickname(order.getUserId()));
            vo.setUserAvatar(crossModuleMapper.selectUserAvatar(order.getUserId()));
            if (order.getPlayerId() != null) {
                vo.setPlayerNickname(crossModuleMapper.selectPlayerNickname(order.getPlayerId()));
                vo.setPlayerAvatar(crossModuleMapper.selectPlayerAvatar(order.getPlayerId()));
            }
            List<OrderProgress> progress = orderProgressService.list(
                    new LambdaQueryWrapper<OrderProgress>()
                            .eq(OrderProgress::getOrderId, order.getId())
                            .orderByAsc(OrderProgress::getCreatedAt)
            );
            vo.setProgress(progress);
        }
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void createComplaint(Complaint complaint, Long actorId, String actorType) {
        Order order = orderService.getOne(new LambdaQueryWrapper<Order>()
                .eq(Order::getId, complaint.getOrderId()).last("FOR UPDATE"));
        if (!canAccessUser(actorId, actorType, order == null ? null : order.getUserId())) {
            throw new BusinessException(404, "订单不存在");
        }

        String status = order.getStatus();
        boolean afterSaleWindow = false;
        // 确认或评价后，只有仍有未到释放时间的待结算收益才能发起投诉；不要仅根据订单状态判断售后窗口。
        if ("CONFIRMED".equals(status) || "REVIEWED".equals(status)) {
            afterSaleWindow = !jdbc.queryForList("SELECT id FROM player_income_settlement WHERE order_id=? " +
                    "AND status='PENDING' AND release_at>CURRENT_TIMESTAMP LIMIT 1 FOR UPDATE", Long.class, order.getId()).isEmpty();
        }
        if (!"IN_PROGRESS".equals(status) && !"COMPLETED".equals(status) && !afterSaleWindow) {
            throw new BusinessException("当前订单状态不允许投诉");
        }

        if (OrderLifecycleGuard.hasBlockingRefund(jdbc, order.getId()))
            throw new BusinessException(409, "订单已有关联退款，不能发起投诉");
        if (OrderLifecycleGuard.hasOpenComplaint(jdbc, order.getId()))
            throw new BusinessException("该订单已有进行中的投诉");

        complaint.setUserId(order.getUserId());
        complaint.setPlayerId(order.getPlayerId());
        complaint.setImages(attachmentService.bindToComplaint(order.getId(), actorId, actorType,
                complaint.getAttachmentIds(), complaint.getImages()));
        complaint.setStatus("PENDING");
        save(complaint);

        orderService.disputeOrder(complaint.getOrderId());
        eventPublisher.publishEvent(new BusinessEvent(this, "NEW_COMPLAINT",
                "CS", null, complaint.getOrderId(), "新投诉待处理，订单ID: " + complaint.getOrderId()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void appealComplaint(Complaint complaint, Complaint appeal, Long actorId, String actorType) {
        Long orderId = complaint.getOrderId();
        Order order = orderService.getOne(new LambdaQueryWrapper<Order>().eq(Order::getId, orderId).last("FOR UPDATE"));
        if (order == null) throw new BusinessException(404, "订单不存在");
        complaint = getOne(new LambdaQueryWrapper<Complaint>()
                .eq(Complaint::getId, complaint.getId()).eq(Complaint::getOrderId, orderId).last("FOR UPDATE"));
        if (complaint == null) throw new BusinessException(404, "投诉不存在");
        if (!"RESOLVED".equals(complaint.getStatus())) {
            throw new BusinessException("当前状态不允许申诉");
        }
        if (!canAccessUser(actorId, actorType, complaint.getUserId())) {
            throw new BusinessException(404, "投诉不存在");
        }
        if (OrderLifecycleGuard.hasBlockingRefund(jdbc, orderId))
            throw new BusinessException(409, "订单已有关联退款，不能重新进入争议");
        String from = order.getStatus();
        // 申诉能否重开争议取决于原裁决与订单现状；已结算的重做单不能再进入争议。
        boolean rejected = "REJECT".equals(complaint.getResult())
                && ("CONFIRMED".equals(from) || "REVIEWED".equals(from));
        boolean redo = "REDO".equals(complaint.getResult())
                && ("ACCEPTED".equals(from) || "IN_PROGRESS".equals(from) || "COMPLETED".equals(from));
        if ((!rejected && !redo) || (redo && ComplaintOrderSettlement.isSettled(jdbc, order)))
            throw new BusinessException(409, "当前订单状态与原裁决不允许重新进入争议");
        if (OrderLifecycleGuard.hasOpenComplaint(jdbc, complaint.getOrderId()))
            throw new BusinessException(409, "该订单已有进行中的投诉");
        String reason = appeal.getAppealReason() == null ? "" : appeal.getAppealReason().trim();
        if (reason.isEmpty() || reason.length() > 2000) {
            throw new BusinessException(400, "申诉原因须为1至2000字");
        }
        complaint.setAppealReason(reason);
        complaint.setAppealImages(attachmentService.bindToComplaint(complaint.getOrderId(), actorId, actorType,
                appeal.getAttachmentIds(), appeal.getAppealImages()));
        complaint.setStatus("APPEALING");
        if (jdbc.update("UPDATE `order` SET status='DISPUTED',updated_at=CURRENT_TIMESTAMP WHERE id=? AND status=?",
                orderId, from) != 1 || !updateById(complaint))
            throw new BusinessException(409, "投诉或订单状态已变化");
        OrderProgress progress = new OrderProgress();
        progress.setOrderId(orderId);
        progress.setType("STATUS_CHANGE");
        progress.setFromStatus(from);
        progress.setToStatus("DISPUTED");
        progress.setOperatorType(actorType);
        progress.setOperatorId(actorId);
        progress.setContent("客户申诉，重新进入争议处理");
        progress.setCreatedAt(java.time.LocalDateTime.now());
        orderProgressService.save(progress);
        eventPublisher.publishEvent(new BusinessEvent(this, "COMPLAINT_APPEALED", "USER",
                complaint.getUserId(), complaint.getOrderId(), "投诉申诉已提交，等待客服重新处理"));
        if (complaint.getPlayerId() != null) {
            eventPublisher.publishEvent(new BusinessEvent(this, "COMPLAINT_APPEALED", "PLAYER",
                    complaint.getPlayerId(), complaint.getOrderId(), "客户已提交投诉申诉，等待客服重新处理"));
        }
    }
}
