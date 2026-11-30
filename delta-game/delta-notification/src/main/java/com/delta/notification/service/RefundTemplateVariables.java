package com.delta.notification.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

import static com.delta.notification.service.NotificationTemplateValues.*;

/** Resolve the snapshot for the specific queued refund transition, not the latest refund for an order. */
final class RefundTemplateVariables {
    private RefundTemplateVariables() {}

    @FunctionalInterface
    interface Lookup {
        Map<String,Object> one(String sql, Object... args);
    }

    static void resolve(Map<String,String> values, Map<String,Object> row, String event, Long orderId, Lookup lookup) {
        if (refundEvent(event) && orderId != null) {
            // A queued notification can run after another refund for the same order was filed.
            // Historical rows without the new key are usable only when the match is unambiguous.
            Object key = row.get("refund_request_id");
            Map<String,Object> refund = key == null
                    ? lookup.one("SELECT r.* FROM refund_request r WHERE r.order_id=? AND NOT EXISTS "
                            + "(SELECT 1 FROM refund_request x WHERE x.order_id=r.order_id AND x.id<>r.id)", orderId)
                    : lookup.one("SELECT * FROM refund_request WHERE order_id=? AND id=?", orderId, number(key));
            applyRefund(values, refund, event, row.get("created_at"));
        }
    }

    private static boolean refundEvent(String event) {
        return event.startsWith("REFUND_") || "ORDER_REFUNDED".equals(event) || "ORDER_CANCEL_REFUND".equals(event);
    }

    private static void applyRefund(Map<String, String> values, Map<String, Object> r, String event, Object queuedAt) {
        if (r.isEmpty()) return;
        put(values, "refundNo", r.get("refund_no"));
        if (r.get("amount") instanceof BigDecimal amount && amount.signum() > 0)
            put(values, "refundAmount", amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString());
        put(values, "refundReason", hasValue(r.get("reason")) ? r.get("reason") : "未填写退款原因");
        // Describe the queued transition, not the mutable current state at delivery.
        values.put("refundStatus", refundStatus(switch (event) {
            case "REFUND_SUCCEEDED" -> "REFUNDED";
            case "REFUND_FAILED" -> "FAILED";
            case "REFUND_REQUESTED", "REFUND_ADMIN_REJECTED", "REFUND_ADMIN_APPROVED",
                 "REFUND_CS_REVIEWING", "REFUND_CS_REVIEWED", "REFUND_PROCESSING" -> event.substring(7);
            default -> r.get("status");
        }));
        put(values, "refundPaymentMethod", r.get("payment_method"));
        put(values, "refundSubmittedAt", time(r.get("submitted_at")));
        put(values, "refundCsReviewedAt", time(r.get("cs_reviewed_at")));
        put(values, "refundAdminDecidedAt", time(r.get("admin_decided_at")));
        // The signed standard template calls this field “处理时间”. It needs the real
        // action time, including an application or rejection that never reached the channel.
        Object actionTime = switch (event) {
            case "REFUND_REQUESTED" -> r.get("submitted_at");
            case "REFUND_ADMIN_REJECTED", "REFUND_ADMIN_APPROVED" -> r.get("admin_decided_at");
            case "REFUND_CS_REVIEWED" -> r.get("cs_reviewed_at");
            case "REFUND_SUCCEEDED" -> r.get("completed_at");
            case "REFUND_FAILED", "REFUND_CS_REVIEWING" -> queuedAt;
            default -> r.get("processing_at");
        };
        put(values, "refundProcessingAt", time(actionTime != null ? actionTime : queuedAt));
        put(values, "refundCompletedAt", time(r.get("completed_at")));
    }

    private static String refundStatus(Object value) {
        return switch (upper(value)) {
            case "REQUESTED" -> "退款申请待处理";
            case "CS_REVIEWING" -> "客服核验中";
            case "CS_REVIEWED" -> "客服已初审";
            case "ADMIN_APPROVED" -> "退款申请已批准";
            case "ADMIN_REJECTED" -> "退款申请已驳回";
            case "PROCESSING" -> "退款处理中";
            case "REFUNDED" -> "退款成功";
            case "FAILED" -> "退款失败";
            default -> text(value, "-");
        };
    }
}
