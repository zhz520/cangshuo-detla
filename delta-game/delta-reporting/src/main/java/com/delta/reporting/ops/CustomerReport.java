package com.delta.reporting.ops;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class CustomerReport {
    private CustomerReport() {}

    private static final String FACTS = OpsOrderFacts.PAID + """
            , valid AS (
              SELECT o.*,u.created_at registered_at,
                     ROW_NUMBER() OVER (PARTITION BY o.user_id ORDER BY paid_at,id) seq,
                     COUNT(*) OVER (PARTITION BY o.user_id) lifetime
              FROM orders o JOIN `user` u ON u.id=o.user_id AND u.deleted=0 AND u.is_guest=0
              WHERE paid_at<:end AND returned<amount
            ), firsts AS (
              SELECT *, TIMESTAMPDIFF(SECOND,registered_at,paid_at) seconds_to_pay
              FROM valid WHERE seq=1 AND registered_at>=:start AND registered_at<:end
                AND paid_at>=registered_at
            ), buyers AS (
              SELECT user_id,MAX(lifetime) lifetime,COUNT(*) frequency FROM valid
              WHERE paid_at>=:start GROUP BY user_id
            )
            """;

    static Map<String,Object> read(NamedParameterJdbcTemplate db, OpsPeriod period, boolean weekly) {
        var args = period.args();
        var summary = db.queryForMap(FACTS + """
                , times AS (
                  SELECT seconds_to_pay,ROW_NUMBER() OVER(ORDER BY seconds_to_pay,user_id) pos,
                         COUNT(*) OVER() n FROM firsts
                )
                SELECT (SELECT COUNT(*) FROM `user` WHERE deleted=0 AND is_guest=0
                         AND created_at>=:start AND created_at<:end) registeredUsers,
                       COUNT(*) firstOrderUsers,ROUND(AVG(seconds_to_pay)/3600,2) avgHours,
                       ROUND(AVG(CASE WHEN pos IN (FLOOR((n+1)/2),FLOOR((n+2)/2))
                                      THEN seconds_to_pay END)/3600,2) medianHours,
                       (SELECT COUNT(*) FROM buyers) buyers,
                       (SELECT COUNT(*) FROM buyers WHERE lifetime>=2) repeatUsers FROM times
                """, args);
        OpsAnalyticsService.rate(summary,"conversionRate","firstOrderUsers","registeredUsers");
        OpsAnalyticsService.rate(summary,"repeatRate","repeatUsers","buyers");
        var result = OpsAnalyticsService.header(period,summary,summary.get("firstOrderUsers"));
        var trend = new LinkedHashMap<LocalDate,Long>();
        for (var d=period.start(); !d.isAfter(period.end()); d=d.plusDays(1)) trend.put(bucket(d,weekly),0L);
        db.query(FACTS + " SELECT DATE(paid_at) dayKey,COUNT(*) n FROM firsts GROUP BY DATE(paid_at)", args,
                rs -> { trend.merge(bucket(rs.getDate("dayKey").toLocalDate(),weekly),rs.getLong("n"),Long::sum); });
        result.put("trend",trend.entrySet().stream().map(e -> Map.of("date",e.getKey(),"firstOrderUsers",e.getValue())).toList());
        var distribution = new LinkedHashMap<String,Long>();
        List.of("1","2","3-5","6+").forEach(k -> distribution.put(k,0L));
        db.query(FACTS + """
                SELECT CASE WHEN frequency=1 THEN '1' WHEN frequency=2 THEN '2'
                            WHEN frequency<=5 THEN '3-5' ELSE '6+' END bucket, COUNT(*) n
                FROM buyers GROUP BY bucket
                """,args,rs -> { distribution.put(rs.getString("bucket"),rs.getLong("n")); });
        result.put("distribution",distribution.entrySet().stream().map(e -> Map.of("bucket",e.getKey(),"users",e.getValue())).toList());
        var rows = db.queryForList(FACTS + " SELECT " + OpsOrderFacts.MASK + """
                 AS maskedNickname,DATE_FORMAT(f.registered_at,'%Y-%m-%dT%H:%i:%s') registeredAt,
                 DATE_FORMAT(f.paid_at,'%Y-%m-%dT%H:%i:%s') firstOrderAt,f.product_name firstProduct,
                 f.amount-f.returned firstAmount,f.lifetime effectiveOrders
                 FROM firsts f JOIN `user` u ON u.id=f.user_id ORDER BY f.paid_at DESC,f.id DESC
                 LIMIT :size OFFSET :offset
                """,args);
        OpsAnalyticsService.sanitize(rows,"firstProduct");
        result.put("records",rows);
        return result;
    }

    private static LocalDate bucket(LocalDate day,boolean weekly) {
        return weekly ? day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) : day;
    }
}
