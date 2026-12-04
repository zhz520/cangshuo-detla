package com.delta.finance.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.annotation.OpLog;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.common.customer.CsRoutingService;
import com.delta.pay.refund.OrderRefundWorkflowService;
import com.delta.pay.refund.CustomerRefundView;
import com.delta.pay.refund.RefundCreateRequest;
import com.delta.pay.refund.RefundDecisionRequest;
import com.delta.pay.refund.RefundRequest;
import com.delta.pay.refund.RefundReviewRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 区分客户售后、客服初审和终审接口；决定权限及资金状态由工作流复核。 */
@RestController
@RequiredArgsConstructor
public class RefundController {
    private final OrderRefundWorkflowService refunds;
    private final CsRoutingService csRouting;
    private final com.delta.common.membership.CustomerMembershipQuery memberships;

    /** 从登录身份取得买家或游客身份，服务端再确认其与订单的关系。 */
    @PostMapping("/order/{orderId}/refunds")
    public R<CustomerRefundView> requestByCustomer(@PathVariable Long orderId,
                                                   @RequestBody RefundCreateRequest request) {
        Long actor = SecurityUtils.getUserId();
        String type = SecurityUtils.getUserType();
        return R.ok(CustomerRefundView.from(refunds.requestByCustomer(orderId, actor, type, request), actor, type));
    }

    /** 只允许原申请方撤回尚可撤销的退款申请。 */
    @PostMapping("/refund/{id}/cancel")
    @PreAuthorize("hasAnyRole('USER','GUEST')")
    public R<CustomerRefundView> cancelPendingCustomerRefund(@PathVariable Long id) {
        Long actor = SecurityUtils.getUserId();
        String type = SecurityUtils.getUserType();
        return R.ok(CustomerRefundView.from(refunds.cancelByCustomer(id, actor, type), actor, type));
    }

    @GetMapping("/order/{orderId}/refunds")
    public R<List<CustomerRefundView>> customerHistory(@PathVariable Long orderId) {
        Long actor = SecurityUtils.getUserId();
        String type = SecurityUtils.getUserType();
        return R.ok(refunds.historyForCustomer(orderId, actor, type).stream()
                .map(request -> CustomerRefundView.from(request, actor, type)).toList());
    }

    /** 客服先核对订单处理范围；这里只创建退款申请，不直接退款。 */
    @OpLog(module = "refund", operation = "客服创建退款申请")
    @PostMapping("/cs/refunds/{orderId}")
    @PreAuthorize("hasAnyRole('ADMIN','CS') and @staffPermissions.allowed('order.refund')")
    public R<RefundRequest> createByStaff(@PathVariable Long orderId,
                                           @RequestBody RefundCreateRequest request) {
        assertCsOrder(orderId);
        return R.ok(refunds.createByStaff(orderId, SecurityUtils.getUserId(),
                SecurityUtils.getUserType(), request));
    }

    @GetMapping("/cs/refunds")
    @PreAuthorize("hasAnyRole('ADMIN','CS') and @staffPermissions.allowed('order.refund')")
    public R<Page<RefundRequest>> csList(PageQuery query,
                                         @RequestParam(required = false) String status,
                                         @RequestParam(required = false) String orderNo) {
        var page = refunds.page(query.getPageNum(), query.getPageSize(), status, orderNo,
                "CS".equals(SecurityUtils.getUserType()) ? SecurityUtils.getUserId() : null);
        enrichMembership(page.getRecords());
        return R.ok(page);
    }

    @GetMapping("/cs/refunds/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','CS') and @staffPermissions.allowed('order.refund')")
    public R<RefundRequest> csDetail(@PathVariable Long id) {
        RefundRequest request = refunds.staffDetail(id, "CS".equals(SecurityUtils.getUserType()) ? SecurityUtils.getUserId() : null);
        assertCsOrder(request.getOrderId());
        enrichMembership(List.of(request));
        return R.ok(request);
    }

    @GetMapping("/cs/refunds/{id}/audit")
    @PreAuthorize("hasAnyRole('ADMIN','CS') and @staffPermissions.allowed('order.refund')")
    public R<List<java.util.Map<String, Object>>> audit(@PathVariable Long id) {
        assertCsOrder(refunds.getRequired(id).getOrderId());
        return R.ok(refunds.auditTrail(id));
    }

    /** 进入初审前检查该客服能否处理申请关联的订单。 */
    @OpLog(module = "refund", operation = "客服开始退款初审")
    @PostMapping("/cs/refunds/{id}/review/start")
    @PreAuthorize("hasAnyRole('ADMIN','CS') and @staffPermissions.allowed('order.refund')")
    public R<RefundRequest> startReview(@PathVariable Long id) {
        assertCsOrder(refunds.getRequired(id).getOrderId());
        return R.ok(refunds.startReview(id, SecurityUtils.getUserId(), SecurityUtils.getUserType()));
    }

    /** 提交客服初审建议及说明；是否出款仍取决于终审和渠道结果。 */
    @OpLog(module = "refund", operation = "客服提交退款初审")
    @PostMapping("/cs/refunds/{id}/review")
    @PreAuthorize("hasAnyRole('ADMIN','CS') and @staffPermissions.allowed('order.refund')")
    public R<RefundRequest> submitReview(@PathVariable Long id, @RequestBody RefundReviewRequest review) {
        assertCsOrder(refunds.getRequired(id).getOrderId());
        return R.ok(refunds.submitPreliminaryReview(id, SecurityUtils.getUserId(),
                SecurityUtils.getUserType(), review));
    }

    @GetMapping("/admin/refunds")
    @PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('order.refund')")
    public R<Page<RefundRequest>> adminList(PageQuery query,
                                            @RequestParam(required = false) String status,
                                            @RequestParam(required = false) String orderNo) {
        var page = refunds.page(query.getPageNum(), query.getPageSize(), status, orderNo, null);
        enrichMembership(page.getRecords());
        return R.ok(page);
    }

    @GetMapping("/admin/refunds/{id}")
    @PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('order.refund')")
    public R<RefundRequest> adminDetail(@PathVariable Long id) {
        var refund = refunds.staffDetail(id, null);
        enrichMembership(List.of(refund));
        return R.ok(refund);
    }

    /** 传递当前工作人员身份，由退款服务复核终审权限和状态。 */
    @OpLog(module = "refund", operation = "同意退款")
    @PostMapping({"/cs/refunds/{id}/approve", "/admin/refunds/{id}/approve"})
    @PreAuthorize("hasAnyRole('ADMIN','CS') and @staffPermissions.allowed('order.refund')")
    public R<RefundRequest> approve(@PathVariable Long id, @RequestBody(required = false) RefundDecisionRequest decision) {
        return R.ok(refunds.approve(id, SecurityUtils.getUserId(), SecurityUtils.getUserType(), decision));
    }

    @OpLog(module = "refund", operation = "驳回退款")
    @PostMapping({"/cs/refunds/{id}/reject", "/admin/refunds/{id}/reject"})
    @PreAuthorize("hasAnyRole('ADMIN','CS') and @staffPermissions.allowed('order.refund')")
    public R<RefundRequest> reject(@PathVariable Long id, @RequestBody RefundDecisionRequest decision) {
        return R.ok(refunds.reject(id, SecurityUtils.getUserId(), SecurityUtils.getUserType(), decision));
    }

    /** 由退款工作流按已有退款单和渠道状态决定是否可重试，不重新建立订单。 */
    @OpLog(module = "refund", operation = "重试退款")
    @PostMapping({"/cs/refunds/{id}/retry", "/admin/refunds/{id}/retry"})
    @PreAuthorize("hasAnyRole('ADMIN','CS') and @staffPermissions.allowed('order.refund')")
    public R<RefundRequest> retry(@PathVariable Long id) {
        return R.ok(refunds.retry(id, SecurityUtils.getUserId(), SecurityUtils.getUserType()));
    }

    private void enrichMembership(List<RefundRequest> requests) {
        var tiers = memberships.find(requests.stream().map(RefundRequest::getUserId).toList());
        requests.forEach(request -> request.setCustomerMembership(tiers.get(request.getUserId())));
    }

    private void assertCsOrder(Long orderId) {
        if ("CS".equals(SecurityUtils.getUserType())) {
            csRouting.assertCsCanHandleOrder(orderId, SecurityUtils.getUserId());
        }
    }
}
