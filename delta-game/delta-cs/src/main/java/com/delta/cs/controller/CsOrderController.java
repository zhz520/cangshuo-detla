package com.delta.cs.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderProgress;
import com.delta.order.service.OrderProgressService;
import com.delta.order.service.OrderService;
import com.delta.order.service.OrderViewService;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.common.customer.CsRoutingService;
import com.delta.pay.refund.OrderRefundWorkflowService;
import com.delta.pay.refund.RefundCreateRequest;
import com.delta.pay.refund.RefundRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/cs/order")
@RequiredArgsConstructor
public class CsOrderController {
    private final OrderService orderService;
    private final OrderProgressService orderProgressService;
    private final OrderViewService orderView;
    private final OrderRefundWorkflowService refunds;
    private final CsRoutingService csRouting;

    // 客服队列只含本人负责和未分配的未归档订单；异常条件在分页前应用。
    @GetMapping("/list")
    public R<Page<Order>> list(PageQuery query, @RequestParam(value = "status", required = false) String status,
                                @RequestParam(value = "orderNo", required = false) String orderNo,
                                @RequestParam(value = "keyword", required = false) String keyword,
                                @RequestParam(value = "userId", required = false) Long userId,
                                @RequestParam(value = "playerId", required = false) Long playerId,
                                @RequestParam(value = "exceptionType", required = false) String exceptionType) {
        LambdaQueryWrapper<Order> w = com.delta.order.service.StaffOrderExceptions.listQuery(exceptionType)
                .eq(Order::getArchived,0)
                .apply("(cs_id = {0} OR cs_id IS NULL)", SecurityUtils.getUserId())
                .eq(userId != null, Order::getUserId, userId)
                .eq(playerId != null, Order::getPlayerId, playerId)
                .eq(status != null && !status.isEmpty(), Order::getStatus, status)
                .and((keyword != null && !keyword.isEmpty()) || (orderNo != null && !orderNo.isEmpty()), qw -> {
                    if (orderNo != null && !orderNo.isEmpty()) qw.like(Order::getOrderNo, orderNo);
                    else if (keyword != null && !keyword.isEmpty()) qw.like(Order::getOrderNo, keyword);
                })
                .orderByDesc(Order::getCreatedAt);
        Page<Order> page = orderService.page(new Page<>(query.getPageNum(), query.getPageSize()), w);
        orderView.enrichStaffOrders(page.getRecords(), true);
        return R.ok(page);
    }

    @GetMapping("/{id}")
    public R<Order> detail(@PathVariable Long id) {
        csRouting.assertCsCanHandleOrder(id, SecurityUtils.getUserId());
        Order order = orderService.getOne(com.delta.order.service.StaffOrderExceptions.listQuery(null)
                .eq(Order::getId, id).eq(Order::getArchived, 0)
                .apply("(cs_id = {0} OR cs_id IS NULL)", SecurityUtils.getUserId()));
        if (order == null) return R.fail(404, "订单不存在或已转派");
        orderView.enrichStaffOrders(List.of(order), false);
        return R.ok(order);
    }

    @GetMapping("/{id}/progress")
    public R<List<OrderProgress>> progress(@PathVariable Long id) {
        csRouting.assertCsCanHandleOrder(id, SecurityUtils.getUserId());
        return R.ok(orderProgressService.list(new LambdaQueryWrapper<OrderProgress>()
                .eq(OrderProgress::getOrderId, id).orderByAsc(OrderProgress::getCreatedAt)));
    }

    @org.springframework.security.access.prepost.PreAuthorize("hasRole('CS') and @staffPermissions.allowed('order.manage')")
    @com.delta.common.annotation.OpLog(module="order",operation="指派打手")
    @PostMapping("/{id}/assign/{playerId}")
    public R<Void> assign(@PathVariable Long id, @PathVariable Long playerId) {
        csRouting.assertCsCanHandleOrder(id, SecurityUtils.getUserId());
        orderService.assignOrder(id, playerId, "CS", SecurityUtils.getUserId());
        return R.ok();
    }

    // 发起退款需有显式退款权限并能处理该订单；此入口创建申请，不直接打款。
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('CS') and @staffPermissions.allowed('order.refund')")
    @com.delta.common.annotation.OpLog(module="order",operation="创建订单退款申请")
    @PostMapping("/{id}/refund")
    public R<RefundRequest> refund(@PathVariable Long id) {
        csRouting.assertCsCanHandleOrder(id, SecurityUtils.getUserId());
        RefundCreateRequest request = new RefundCreateRequest();
        request.setReason("客服发起订单退款申请");
        return R.ok(refunds.createByStaff(id, SecurityUtils.getUserId(), SecurityUtils.getUserType(), request));
    }

    @org.springframework.security.access.prepost.PreAuthorize("hasRole('CS') and @staffPermissions.allowed('order.manage')")
    @com.delta.common.annotation.OpLog(module="order",operation="手动结单")
    @PostMapping("/{id}/confirm")
    public R<Void> confirm(@PathVariable Long id) {
        csRouting.assertCsCanHandleOrder(id, SecurityUtils.getUserId());
        orderService.manualConfirmOrder(id, SecurityUtils.getUserId(), "CS");
        return R.ok();
    }

    /** 客服查看用户消费榜单（复用统计 Mapper） */
    @GetMapping("/spending-rank")
    public R<java.util.List<java.util.Map<String, Object>>> spendingRank(
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return R.ok(orderView.spendingRank(limit));
    }
}
