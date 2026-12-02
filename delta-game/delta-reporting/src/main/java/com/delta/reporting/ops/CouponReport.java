package com.delta.reporting.ops;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.Map;

final class CouponReport {
    private CouponReport() {}

    // Separate grains: claim cohort (one row per issued coupon), realized flows (one row
    // per affected order, even after the coupon is returned and used on another order).
    private static final String METRICS = """
            SUM(claimed) claimed,SUM(cohort_used) cohortRedeemed,SUM(paid) redeemed,
            COUNT(DISTINCT buyer) buyers,SUM(restored) recovered,SUM(turnover) turnover,SUM(discount) netDiscount
            """;

    static Map<String,Object> read(NamedParameterJdbcTemplate db,OpsPeriod period,Long templateId) {
        var args = period.args();
        String filter = "";
        if (templateId!=null) {
            args.addValue("templateId",templateId);
            filter=" WHERE c.template_id=:templateId ";
        }
        var facts = OpsOrderFacts.PAID + """
                , coupons AS (
                  SELECT c.id,c.user_id,c.template_id,c.used_order_id,c.status,c.claimed_at FROM user_coupon c
                """ + filter + """
                ), sales AS (
                  SELECT o.*,c.template_id,c.status coupon_status,c.used_order_id,
                     CASE WHEN o.paid_at>=:start THEN 1 ELSE 0 END paid,
                     CASE WHEN o.prior_return<o.amount AND o.prior_return+o.period_return>=o.amount
                               AND o.undated_return=0 THEN 1 ELSE 0 END full_reversal
                  FROM orders o JOIN coupons c ON c.id=o.coupon_id AND c.user_id=o.user_id
                  WHERE o.paid_at<:end AND o.coupon_discount_amount>0
                ), affected AS (
                  SELECT s.*, (paid*(amount-undated_return)
                            -LEAST(period_return,GREATEST(0,amount-undated_return-prior_return))) turnover,
                         CASE WHEN undated_full=1 THEN 0 ELSE (paid-full_reversal)*coupon_discount_amount END discount,
                         CASE WHEN undated_full=1 THEN NULL
                              WHEN returned<amount THEN 0
                              WHEN full_reversal=0 THEN NULL
                              WHEN used_order_id=id AND coupon_status='USED' THEN 0
                              WHEN (used_order_id IS NULL AND coupon_status IN ('AVAILABLE','EXPIRED'))
                                OR (used_order_id<>id AND coupon_status IN ('USED','LOCKED')) THEN 1
                              ELSE NULL END restored
                  FROM sales s WHERE paid=1 OR period_return>0
                ), flow AS (
                  SELECT c.template_id,1 claimed,
                        (EXISTS(SELECT 1 FROM sales s WHERE s.coupon_id=c.id)) cohort_used,
                         0 paid,NULL buyer,0 restored,0 turnover,0 discount,0 affected_order
                  FROM coupons c WHERE c.claimed_at>=FROM_UNIXTIME(:sEpoch) AND c.claimed_at<FROM_UNIXTIME(:eEpoch)
                  UNION ALL
                  SELECT template_id,0,0,paid,CASE WHEN paid=1 THEN user_id END,COALESCE(restored,0),turnover,discount,1
                  FROM affected
                )
                """;
        var summary = db.queryForMap(facts+" SELECT "+METRICS+",SUM(affected_order) total FROM flow",args);
        summary.replaceAll((k,v) -> v==null ? 0 : v);
        OpsAnalyticsService.rate(summary,"redemptionRate","cohortRedeemed","claimed");
        var result = OpsAnalyticsService.header(period,summary,summary.remove("total"));
        var ranking = db.queryForList(facts+" SELECT f.template_id templateId,t.name templateName,"+METRICS+"""
                 FROM flow f JOIN (SELECT id,name FROM coupon_template) t ON t.id=f.template_id GROUP BY f.template_id,t.name
                 ORDER BY netDiscount DESC,redeemed DESC,f.template_id LIMIT 100
                """,args);
        ranking.forEach(row -> OpsAnalyticsService.rate(row,"redemptionRate","cohortRedeemed","claimed"));
        OpsAnalyticsService.sanitize(ranking,"templateName");
        result.put("ranking",ranking);
        var rows = db.queryForList(facts+" SELECT "+OpsOrderFacts.MASK+"""
                 AS maskedNickname,s.order_no orderNo,s.coupon_name couponName,s.status orderStatus,
                 s.amount+s.coupon_discount_amount+COALESCE(s.member_discount_amount,0) originalAmount,
                 s.coupon_discount_amount discountAmount,s.restored recovered,s.paid paidInPeriod,
                 CASE WHEN s.period_return>0 THEN 1 WHEN s.undated_return>0 THEN NULL ELSE 0 END refundedInPeriod,
                 CASE WHEN s.undated_return>0 THEN 1 ELSE 0 END refundTimeUnknown,s.discount netDiscount
                 FROM affected s LEFT JOIN `user` u ON u.id=s.user_id
                 ORDER BY COALESCE(s.period_refund_time,s.paid_at) DESC,s.id DESC LIMIT :size OFFSET :offset
                """,args);
        for (var row : rows) {
            for (String field : new String[]{"recovered","paidInPeriod","refundedInPeriod","refundTimeUnknown"}) {
                if (row.get(field) instanceof Number n) row.put(field,n.intValue()!=0);
            }
        }
        OpsAnalyticsService.sanitize(rows,"couponName");
        result.put("records",rows);
        return result;
    }
}
