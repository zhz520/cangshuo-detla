package com.delta.reporting.ops;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.Map;

final class RefundReport {
    private RefundReport() {}

    // Separate event clocks: a request submitted in March and paid back in April contributes
    // one March application, one April completed refund. Do not join requests to payments:
    // a retried payment or rejected request must not multiply either side of the rate.
    private static final String REQUESTS = """
            , submitted AS (
              SELECT r.id,r.order_id,r.reason,r.source_type FROM refund_request r
              JOIN `order` o ON o.id=r.order_id AND o.deleted=0
              WHERE r.submitted_at>=FROM_UNIXTIME(:sEpoch) AND r.submitted_at<FROM_UNIXTIME(:eEpoch)
            ), success AS (
              SELECT o.product_id,o.product_name,o.user_id,r.id,r.reason,r.source_type,r.amount
              FROM refund_request r JOIN `order` o ON o.id=r.order_id AND o.deleted=0
              WHERE r.status='REFUNDED' AND r.completed_at>=FROM_UNIXTIME(:sEpoch) AND r.completed_at<FROM_UNIXTIME(:eEpoch)
            ), activity AS (
              SELECT product_id,user_id,product_name,1 paid,0 refunds,0 amount FROM orders
                WHERE paid_at>=:start AND paid_at<:end
              UNION ALL
              SELECT product_id,user_id,product_name,0,1,amount FROM success
            )
            """;

    private static final String MEASURES = """
            COALESCE(SUM(paid),0) paidOrders,COALESCE(SUM(refunds),0) refunded,
            COALESCE(SUM(amount),0) refundAmount,
            ROUND(100*SUM(refunds)/NULLIF(SUM(paid),0),2) refundRate
            """;

    // No structured reason code exists. Only emit these publicly documented buckets, never
    // the free-form input (customers can put a phone number or an identity document in it).
    private static final String CATEGORY = """
            CASE WHEN source_type='COMPLAINT' THEN '投诉仲裁'
                 WHEN reason REGEXP '重复|多拍' THEN '重复下单'
                 WHEN reason REGEXP '质量|服务态度|服务问题|不符合|未达标' THEN '服务质量'
                 WHEN reason REGEXP '超时|未接单|未开[始单]|未服务|未履约' THEN '未履约或超时'
                 WHEN source_type='CANCELLATION' OR reason REGEXP '取消|不想要|不需要|拍错' THEN '取消或误购'
                 ELSE '其他' END
            """;

    static Map<String,Object> read(NamedParameterJdbcTemplate db, OpsPeriod period, boolean byRate) {
        String facts = OpsOrderFacts.PAID+REQUESTS;
        var args = period.args();
        var summary = db.queryForMap(facts+" SELECT (SELECT COUNT(*) FROM submitted) requests,"
                +"COUNT(DISTINCT CASE WHEN refunds>0 THEN user_id END) total,"+MEASURES+" FROM activity",args);
        var result = OpsAnalyticsService.header(period,summary,summary.remove("total"));
        var ranking = db.queryForList(facts+" SELECT product_id productId,MAX(product_name) productName,"+MEASURES+"""
                 FROM activity GROUP BY product_id HAVING SUM(refunds)>0 ORDER BY
                """+(byRate ? " refundRate DESC,refunded DESC," : " refunded DESC,refundRate DESC,")
                +" product_id LIMIT 100",args);
        OpsAnalyticsService.sanitize(ranking,"productName");
        result.put("ranking",ranking);
        var dist = db.queryForList(facts+"""
                , reasons AS (
                  SELECT reason,source_type,1 applied,0 amount FROM submitted
                  UNION ALL SELECT reason,source_type,0,amount FROM success
                )
                SELECT """+" "+CATEGORY+"""
                 AS category,SUM(applied) requests,SUM(amount) refundAmount
                 FROM reasons GROUP BY category ORDER BY requests DESC,category
                """,args);
        for (var row : dist) {
            row.put("reason",row.remove("category"));
            row.put("share",OpsAnalyticsService.percent(row.get("requests"),summary.get("requests")));
        }
        result.put("distribution",dist);
        result.put("records",db.queryForList(facts+", ranked AS (SELECT user_id,"+MEASURES+"""
                 FROM activity GROUP BY user_id HAVING SUM(refunds)>0)
                 SELECT """+" "+OpsOrderFacts.MASK+"""
                 AS maskedNickname,r.refunded,r.refundAmount,r.paidOrders,r.refundRate
                 FROM ranked r LEFT JOIN `user` u ON u.id=r.user_id
                 ORDER BY r.refunded DESC,r.refundAmount DESC,r.user_id LIMIT :size OFFSET :offset
                """,args));
        return result;
    }
}
