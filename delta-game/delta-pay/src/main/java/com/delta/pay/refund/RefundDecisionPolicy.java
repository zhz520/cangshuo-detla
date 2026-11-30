package com.delta.pay.refund;

import com.delta.common.exception.BusinessException;
import com.delta.common.security.service.StaffPermissions;
import com.delta.common.utils.Money;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Decision authorization and payment checks. Called within the workflow transaction. */
@Component
@RequiredArgsConstructor
public class RefundDecisionPolicy {
    private final JdbcTemplate jdbc;
    private final StaffPermissions permissions;

    String requireGrant(Long id, String role) {
        if (id == null || id <= 0 || !Set.of("ADMIN", "CS").contains(role)
                || !permissions.forStaff(id, role).contains("order.refund"))
            throw new BusinessException(403, "当前角色没有退款审批权限");
        return role;
    }

    void lockOrder(Long orderId, Long decisionCsId) {
        List<Long> owners = jdbc.queryForList("SELECT cs_id FROM `order` WHERE id=? FOR UPDATE", Long.class, orderId);
        if (owners.isEmpty()) throw new BusinessException(404, "订单不存在");
        if (decisionCsId != null && !decisionCsId.equals(owners.get(0)))
            throw new BusinessException(403, "只能审批当前归属自己的订单退款");
    }

    /** False means the existing channel instruction is already queued; true requires first dispatch. */
    boolean prepareRetry(RefundRequest request) {
        Map<String, Object> payment = lockPayment(request);
        String status = String.valueOf(payment.get("status"));
        if ("REFUND_FAILED".equals(status) || "REFUNDING".equals(status)) {
            // Requeue the same channel instruction only. Never allocate another external refund number.
            if (request.getChannelRefundNo() == null || request.getChannelRefundNo().isBlank()
                    || !request.getChannelRefundNo().equals(payment.get("refund_no"))
                    || payment.get("refund_amount") == null
                    || request.getAmount().compareTo((BigDecimal) payment.get("refund_amount")) != 0)
                throw new BusinessException(409, "原渠道退款记录不一致，请先核账");
            if ("REFUND_FAILED".equals(status))
                jdbc.update("UPDATE payment SET status='REFUNDING',updated_at=CURRENT_TIMESTAMP WHERE id=?",
                        request.getPaymentId());
        } else if (!"PAID".equals(status) || payment.get("refund_no") != null || request.getChannelRefundNo() != null) {
            throw new BusinessException(409, "支付记录状态不允许重试退款");
        }
        return "PAID".equals(status);
    }

    void requireRefundablePayment(RefundRequest request) {
        String status = String.valueOf(lockPayment(request).get("status"));
        if (!"PAID".equals(status))
            throw new BusinessException(409, "支付记录已经不再可退款");
    }

    private Map<String, Object> lockPayment(RefundRequest request) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT order_id,user_id,biz_type,pay_method,amount,status,refund_no,refund_amount FROM payment WHERE id=? FOR UPDATE",
                request.getPaymentId());
        if (rows.isEmpty()) throw new BusinessException(409, "原支付记录不存在");
        Map<String, Object> payment = rows.get(0);
        if (!"ORDER".equals(payment.get("biz_type")) || !(payment.get("order_id") instanceof Number orderId)
                || request.getOrderId() != orderId.longValue()
                || !(payment.get("user_id") instanceof Number userId) || request.getUserId() != userId.longValue()
                || !java.util.Objects.equals(request.getPaymentMethod(), payment.get("pay_method")))
            throw new BusinessException(409, "退款申请与支付记录不一致");
        Money.positive(request.getAmount());
        if (request.getAmount().compareTo((BigDecimal) payment.get("amount")) != 0)
            throw new BusinessException(409, "整单退款金额与实付金额不一致");
        return payment;
    }
}
