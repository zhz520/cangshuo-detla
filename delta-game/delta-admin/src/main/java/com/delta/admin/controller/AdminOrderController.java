package com.delta.admin.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import com.delta.admin.service.AdminOrderManagement;
import com.delta.admin.service.AdminOrderManagement.*;
import com.delta.common.exception.BusinessException;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderPlayer;
import com.delta.order.entity.OrderProgress;
import com.delta.order.service.OrderProgressService;
import com.delta.order.service.OrderPlayerService;
import com.delta.order.service.OrderService;
import com.delta.order.service.OrderViewService;
import com.delta.common.annotation.OpLog;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.pay.refund.OrderRefundWorkflowService;
import com.delta.pay.refund.RefundCreateRequest;
import com.delta.pay.refund.RefundRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;

/** 后台订单读写入口；订单操作权限在入口检查，生命周期和资金处理由对应业务服务完成。 */
@RestController
@Import(AdminOrderManagement.class)
@RequestMapping("/admin/order")
@RequiredArgsConstructor
public class AdminOrderController {
    @Autowired
    private AdminOrderManagement commands;
    private static final String MANAGE = "hasRole('ADMIN') and @staffPermissions.allowed('order.manage')";

    private final OrderService orderService;
    private final OrderProgressService orderProgressService;
    private final OrderPlayerService orderPlayerService;
    private final OrderViewService orderView;
    private final OrderRefundWorkflowService refunds;

    @GetMapping("/list")
    public R<Page<Order>> list(PageQuery query,
                                @RequestParam(value = "status", required = false) String status,
                                @RequestParam(value = "orderNo", required = false) String orderNo,
                                @RequestParam(value = "playerId", required = false) Long playerId,
                                @RequestParam(value = "userId", required = false) Long userId,
                                @RequestParam(value = "csId", required = false) Long csId,
                                @RequestParam(value = "exceptionType", required = false) String exceptionType) {
        LambdaQueryWrapper<Order> w = com.delta.order.service.StaffOrderExceptions.listQuery(exceptionType)
                .eq(Order::getArchived,0)
                .eq(status != null && !status.isEmpty(), Order::getStatus, status)
                .eq(playerId != null, Order::getPlayerId, playerId)
                .eq(userId != null, Order::getUserId, userId)
                .apply(csId != null && csId > 0, "cs_id = {0}", csId)
                .apply(csId != null && csId == 0, "cs_id IS NULL")
                .like(orderNo != null && !orderNo.isEmpty(), Order::getOrderNo, orderNo)
                .orderByDesc(Order::getCreatedAt);
        Page<Order> page = orderService.page(new Page<>(query.getPageNum(), query.getPageSize()), w);
        orderView.enrichStaffOrders(page.getRecords(), false);
        return R.ok(page);
    }

    @GetMapping("/{id}")
    public R<Order> detail(@PathVariable Long id) {
        Order order = orderService.getOne(com.delta.order.service.StaffOrderExceptions.listQuery(null)
                .eq(Order::getId, id).eq(Order::getArchived, 0));
        if (order==null) return R.fail(404,"订单不存在");
        orderView.enrichStaffOrders(List.of(order), false);
        List<OrderPlayer> teammates = orderPlayerService.list(new LambdaQueryWrapper<OrderPlayer>()
                .eq(OrderPlayer::getOrderId, id)
                .eq(OrderPlayer::getRole, "TEAMMATE")
                .orderByAsc(OrderPlayer::getInvitedAt)
                .orderByAsc(OrderPlayer::getId));
        for (OrderPlayer teammate : teammates) {
            orderView.enrichTeammate(teammate);
        }
        order.setTeammates(teammates);
        return R.ok(order);
    }

    @GetMapping("/{id}/progress")
    public R<List<OrderProgress>> progress(@PathVariable Long id) {
        Order order = orderService.getById(id);
        if (order==null || Integer.valueOf(1).equals(order.getArchived())) return R.fail(404,"订单不存在");
        return R.ok(orderProgressService.list(new LambdaQueryWrapper<OrderProgress>()
                .eq(OrderProgress::getOrderId, id).orderByAsc(OrderProgress::getCreatedAt)));
    }

    @PreAuthorize(MANAGE)
    @PostMapping("/manual")
    public R<Order> createManual(@Valid @RequestBody Manual body) {
        return R.ok(commands.create(body));
    }

    @PreAuthorize(MANAGE)
    @PutMapping("/{id}/remark")
    public R<Void> editRemark(@PathVariable Long id, @Valid @RequestBody Note body) {
        commands.edit(id, body);
        return R.ok();
    }

    @PreAuthorize(MANAGE)
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        commands.batch(new Batch(Action.DELETE,List.of(id),null));
        return R.ok();
    }

    @PreAuthorize(MANAGE)
    @PostMapping("/batch")
    public R<Void> batch(@Valid @RequestBody Batch body) {
        commands.batch(body);
        return R.ok();
    }

    @PreAuthorize(MANAGE)
    @PostMapping("/{id}/assign/{playerId}")
    public R<Void> assign(@PathVariable Long id, @PathVariable Long playerId) {
        commands.assignSingle(id, playerId);
        return R.ok();
    }

    @PreAuthorize(MANAGE)
    @PutMapping("/{id}/cs")
    public R<Void> assignCs(@PathVariable Long id, @RequestBody Map<String, Long> body) {
        if (body==null || body.size()!=1 || !body.containsKey("csId")) throw new BusinessException(400,"请选择归属客服");
        commands.batch(new Batch(Action.ASSIGN_CS,List.of(id),body.get("csId")==null ? 0L : body.get("csId")));
        return R.ok();
    }

    @OpLog(module = "order", operation = "创建订单退款申请")
    @PreAuthorize("hasAnyRole('ADMIN','CS') and @staffPermissions.allowed('order.refund')")
    @PostMapping("/{id}/refund")
    public R<RefundRequest> refund(@PathVariable Long id) {
        RefundCreateRequest request = new RefundCreateRequest();
        request.setReason("CS".equals(SecurityUtils.getUserType()) ? "客服发起订单退款申请" : "管理员发起订单退款申请");
        return R.ok(refunds.createByStaff(id, SecurityUtils.getUserId(), SecurityUtils.getUserType(), request));
    }

    @OpLog(module = "order", operation = "手动结单")
    @PreAuthorize(MANAGE)
    @PostMapping("/{id}/confirm")
    public R<Void> confirm(@PathVariable Long id) {
        orderService.manualConfirmOrder(id, SecurityUtils.getUserId(), "ADMIN");
        return R.ok();
    }
}
