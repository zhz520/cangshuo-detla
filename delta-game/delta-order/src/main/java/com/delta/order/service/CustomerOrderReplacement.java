package com.delta.order.service;

import org.springframework.jdbc.core.JdbcTemplate;
import com.delta.common.order.OrderLifecycleGuard;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.domain.R;
import com.delta.order.entity.Order;
import com.delta.order.entity.PlayerReplaceRequest;
import com.delta.common.event.BusinessEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CustomerOrderReplacement {
    private final JdbcTemplate jdbc;
    private final OrderService orderService;
    private final PlayerReplaceRequestService replaceRequestService;
    private final ApplicationEventPublisher eventPublisher;
    private final CustomerOrderQueries queries;

    @Transactional(rollbackFor = Exception.class)
    public R<Void> requestReplace(Long id, PlayerReplaceRequest req) {
        if(req==null) return R.fail(400,"请填写换人原因");
        PlayerReplaceRequest supplied=req;req=new PlayerReplaceRequest();req.setReason(supplied.getReason());
        if(req.getReason()==null || req.getReason().isBlank() || req.getReason().length()>1000) return R.fail(400,"换人原因长度不符合要求");
        Order order = orderService.getById(id);
        queries.requireOwner(order);
        Long userId = order.getUserId();
        if (!"IN_PROGRESS".equals(order.getStatus())) return R.fail("当前状态不允许申请换人");
        // 进行中只是申请入口条件；退款或未结投诉阻断履约时，也不能发起换人。
        OrderLifecycleGuard.requireFulfillable(jdbc, id);
        // 防重复
        long pending = replaceRequestService.count(new LambdaQueryWrapper<PlayerReplaceRequest>()
                .eq(PlayerReplaceRequest::getOrderId, id)
                .eq(PlayerReplaceRequest::getStatus, "PENDING"));
        if (pending > 0) return R.fail("已有换人申请正在处理中");
        req.setOrderId(id);
        req.setUserId(userId);
        // 记录申请当时的主打手供客服处理；提交申请本身不会更新订单指派。
        req.setOldPlayerId(order.getPlayerId());
        req.setStatus("PENDING");
        req.setCreatedAt(java.time.LocalDateTime.now());
        replaceRequestService.save(req);
        // 通知客服
        eventPublisher.publishEvent(new BusinessEvent(this, "REPLACE_REQUEST",
                "CS", null, id, "用户申请换人，订单ID: " + id));
        return R.ok();
    }
}
