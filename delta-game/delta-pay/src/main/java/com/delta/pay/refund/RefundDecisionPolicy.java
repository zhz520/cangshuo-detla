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
        if (id == null || id <= 0 || !("ADMIN".equals(role) || "CS".equals(role)))
            throw new BusinessException(403, "当前角色没有退款审批权限");
        List<String> grants = permissions.forStaff(id, role);
        if (!grants.contains("order.refund") || grants.contains("demo.read"))
            throw new BusinessException(403, "当前角色没有退款审批权限");
        return role;
    }

    void lockOrder(Long orderId, Long decisionCsId) {
        List<Long> owners = jdbc.queryForList("SELECT cs_id FROM `order` WHERE id=? FOR UPDATE", Long.class, orderId);
        if (owners.isEmpty()) throw new BusinessException(404, "订单不存在");
        if (decisionCsId != null && !decisionCsId.equals(owners.get(0)))
            throw new BusinessException(403, "只能审批当前归属自己的订单退款");
    }

    /** Current locking read under the order lock. Clean closed attempts are not funds.
     * Multiple live instructions or any earlier refund (including partial) need reconciliation. */
    public static Map<String, Object> singleFundedPayment(JdbcTemplate jdbc, Long orderId) {
        var rows = jdbc.queryForList("SELECT id,order_id,user_id,biz_type,status,amount,pay_method,refund_no,refund_amount,refund_time " +
                "FROM payment WHERE order_id=? AND biz_type='ORDER' AND "
                + com.delta.common.order.OrderRefundEligibility.LIVE_PAYMENT + " ORDER BY id FOR UPDATE", orderId);
        if (rows.size() != 1) return null;
        var row = rows.get(0);
        if (!"PAID".equals(row.get("status")) || row.get("refund_no") != null || row.get("refund_time") != null
                || (row.get("refund_amount") instanceof BigDecimal amount && amount.signum() != 0)) return null;
        // Some reconciled historical orders have a posted refund even when the payment row is still PAID.
        if (hasPostedRefund(jdbc, orderId)) return null;
        return row;
    }

    private static boolean hasPostedRefund(JdbcTemplate jdbc, Long orderId) {
        return !jdbc.queryForList("SELECT order_id FROM order_settlement_refund WHERE order_id=? AND refund_amount>0 " +
                        "FOR UPDATE", Long.class, orderId).isEmpty()
                || !jdbc.queryForList("SELECT id FROM `transaction` WHERE related_order_id=? AND "
                        + com.delta.common.order.OrderRefundEligibility.POSTED_REFUND_TX + " LIMIT 1 FOR UPDATE",
                        Long.class, orderId).isEmpty();
    }

    /** False means the existing channel instruction is already queued; true requires first dispatch. */
    boolean prepareRetry(RefundRequest request) {
        Map<String, Object> payment = lockPayment(request);
        if (hasPostedRefund(jdbc, request.getOrderId())
                || !jdbc.queryForList("SELECT id FROM payment WHERE order_id=? AND biz_type='ORDER' AND id<>? " +
                        "AND (status<>'CLOSED' OR refund_no IS NOT NULL OR COALESCE(refund_amount,0)<>0 " +
                        "OR refund_time IS NOT NULL) LIMIT 1 FOR UPDATE", Long.class,
                        request.getOrderId(), request.getPaymentId()).isEmpty())
            throw new BusinessException(409, "订单有其他支付或退款记录，请先核账");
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
        } else if (!"PAID".equals(status) || payment.get("refund_no") != null || payment.get("refund_time") != null
                || (payment.get("refund_amount") instanceof BigDecimal previous && previous.signum() != 0)
                || request.getChannelRefundNo() != null) {
            throw new BusinessException(409, "支付记录状态不允许重试退款");
        }
        return "PAID".equals(status);
    }

    void requireRefundablePayment(RefundRequest request) {
        Map<String, Object> payment = singleFundedPayment(jdbc, request.getOrderId());
        if (payment == null || request.getPaymentId() == null || request.getPaymentId() != ((Number)payment.get("id")).longValue())
            throw new BusinessException(409, "支付记录已经不再可退款");
        validateBinding(request, payment);
    }

    private Map<String, Object> lockPayment(RefundRequest request) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT order_id,user_id,biz_type,pay_method,amount,status,refund_no,refund_amount,refund_time FROM payment WHERE id=? FOR UPDATE",
                request.getPaymentId());
        if (rows.isEmpty()) throw new BusinessException(409, "原支付记录不存在");
        Map<String, Object> payment = rows.get(0);
        validateBinding(request, payment);
        return payment;
    }

    private void validateBinding(RefundRequest request, Map<String,Object> payment) {
        if (!"ORDER".equals(payment.get("biz_type")) || !(payment.get("order_id") instanceof Number orderId)
                || request.getOrderId() != orderId.longValue()
                || !(payment.get("user_id") instanceof Number userId) || request.getUserId() != userId.longValue()
                || !java.util.Objects.equals(request.getPaymentMethod(), payment.get("pay_method")))
            throw new BusinessException(409, "退款申请与支付记录不一致");
        Money.positive(request.getAmount());
        if (request.getAmount().compareTo((BigDecimal) payment.get("amount")) != 0)
            throw new BusinessException(409, "整单退款金额与实付金额不一致");
    }
}
