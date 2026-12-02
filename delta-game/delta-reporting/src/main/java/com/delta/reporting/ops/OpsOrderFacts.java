package com.delta.reporting.ops;

/** One row per paid order, not per payment attempt or coupon. No datasource switching. */
final class OpsOrderFacts {
    private OpsOrderFacts() {}

    // Current finance workflow posts refund_amount before the channel has confirmed the
    // refund. Only REFUNDED is money returned. A partially refunded payment can also
    // leave order.status=REFUNDED; the confirmed amount takes precedence over the label.
    // Where old rows lack a dated refund, the final state is used rather than inventing a date.
    static final String PAID = """
            WITH receipts AS (
              SELECT p.order_id,p.user_id,p.paid_at,p.refund_amount,p.refund_time,p.status,
                     CASE WHEN p.status IN ('REFUNDING','REFUND_FAILED','REFUNDED')
                               AND p.refund_reason IN ('迟到或重复支付自动原路退款','订单已超过支付期限，自动原路退款')
                               AND NOT EXISTS (SELECT 1 FROM refund_request r WHERE r.order_id=p.order_id
                                  AND r.payment_id=p.id AND r.admin_decision='APPROVED')
                          THEN 1 ELSE 0 END auto_reverse
              FROM payment p WHERE p.biz_type='ORDER' AND p.order_id IS NOT NULL
                AND p.status IN ('PAID','REFUNDING','REFUND_FAILED','REFUNDED')
            ), pay AS (
              SELECT order_id, user_id, MIN(paid_at) paid_at,
                     SUM(CASE WHEN status='REFUNDED' THEN COALESCE(refund_amount,0) ELSE 0 END) posted,
                     SUM(CASE WHEN status='REFUNDED' AND (refund_time IS NULL OR refund_time<:end)
                              THEN COALESCE(refund_amount,0) ELSE 0 END) returned,
                     SUM(CASE WHEN status='REFUNDED' AND refund_time<:start
                              THEN COALESCE(refund_amount,0) ELSE 0 END) before_period,
                     SUM(CASE WHEN status='REFUNDED' AND refund_time>=:start AND refund_time<:end
                              THEN COALESCE(refund_amount,0) ELSE 0 END) in_period,
                     SUM(CASE WHEN status='REFUNDED' AND refund_time IS NULL
                              THEN COALESCE(refund_amount,0) ELSE 0 END) undated,
                     MAX(CASE WHEN status='REFUNDED' AND refund_time>=:start AND refund_time<:end
                              THEN refund_time END) period_refund_time
              FROM receipts WHERE auto_reverse=0 GROUP BY order_id,user_id
            ), orders AS (
              SELECT o.id,o.order_no,o.user_id,o.product_id,o.product_name,o.amount,o.status,o.created_at,
                     o.coupon_id,o.coupon_name,o.coupon_discount_amount,o.member_discount_amount,
                     COALESCE(p.paid_at,
                       (SELECT MIN(g.created_at) FROM order_progress g WHERE g.order_id=o.id
                        AND g.from_status='PENDING_PAYMENT' AND g.to_status='PAID'),o.created_at) paid_at,
                     COALESCE(p.before_period,0) prior_return, COALESCE(p.in_period,0) period_return,
                     CASE WHEN o.status='REFUNDED' AND COALESCE(p.posted,0)=0 THEN o.amount
                          ELSE LEAST(o.amount,COALESCE(p.undated,0)) END undated_return,
                     CASE WHEN (o.status='REFUNDED' AND COALESCE(p.posted,0)=0)
                                OR (p.undated>0 AND p.posted>=o.amount) THEN 1 ELSE 0 END undated_full,
                     p.period_refund_time,
                     CASE WHEN o.status='REFUNDED' AND COALESCE(p.posted,0)=0 THEN o.amount
                          ELSE LEAST(o.amount,COALESCE(p.returned,0)) END returned
              FROM `order` o LEFT JOIN pay p ON p.order_id=o.id AND p.user_id=o.user_id
              WHERE o.deleted=0 AND o.created_at<:end AND o.amount>0
                AND (p.order_id IS NOT NULL OR NOT EXISTS (SELECT 1 FROM receipts a
                     WHERE a.order_id=o.id AND a.user_id=o.user_id AND a.auto_reverse=1))
                AND o.status IN ('PAID','ASSIGNED','WAITING_TEAMMATE','ACCEPTED','IN_PROGRESS','COMPLETED',
                                 'CONFIRMED','REVIEWED','DISPUTED','ARBITRATED','REFUNDING','REFUNDED')
            )
            """;

    static final String MASK = """
            CASE WHEN u.nickname IS NOT NULL AND TRIM(u.nickname) REGEXP '^[[:alpha:]]'
                 AND u.deleted=0 AND u.is_guest=0 THEN CONCAT(LEFT(TRIM(u.nickname),1),'**')
                 ELSE '匿名用户' END
            """;
}
