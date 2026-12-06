package com.delta.governance.service;

import com.delta.common.customer.BuyerPrivacy;
import com.delta.governance.dto.PurchaseFeedResponse;
import com.delta.governance.dto.PurchaseFeedResponse.PurchaseFeedItem;
import com.delta.common.membership.CustomerMembershipQuery;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Public display rankings and recent-purchase feed queries. */
@Service
@RequiredArgsConstructor
public class DisplayService {
    private final JdbcTemplate jdbc;
    private final SysConfigService configs;
    private final CustomerMembershipQuery memberships;

    /** 按本月实付减退款后的金额排名；默认公开昵称、头像与主页，用户可在展示设置中降级为脱敏或隐藏。 */
    public Map<String, Object> spending(int limit) {
        if (!enabled("display.spend_rank.enabled")) return disabled();
        int size = Math.max(1, Math.min(limit, 50));
        LocalDateTime start = LocalDate.now().withDayOfMonth(1).atStartOfDay();
        var rows = jdbc.query(
                "SELECT u.id,u.nickname,u.avatar,COALESCE(dp.spend_rank_visible,2) rank_mode," +
                        "SUM(COALESCE(p.amount,0)-COALESCE(p.refund_amount,0)) spend " +
                        "FROM payment p JOIN `order` o ON o.id=p.order_id JOIN `user` u ON u.id=o.user_id " +
                        "LEFT JOIN display_privacy dp ON dp.user_id=u.id " +
                        "WHERE p.biz_type='ORDER' AND p.status IN ('PAID','REFUNDED') AND p.paid_at>=? AND COALESCE(u.is_guest,0)=0 " +
                        "AND u.status=1 AND u.deleted=0 AND COALESCE(dp.spend_rank_visible,2) IN (1,2) " +
                        "GROUP BY u.id,u.nickname,u.avatar,dp.spend_rank_visible HAVING spend>0 ORDER BY spend DESC,u.id ASC LIMIT ?",
                (rs, i) -> new RankRow(rs.getLong("id"), rs.getString("nickname"), rs.getString("avatar"),
                        rs.getBigDecimal("spend"), rs.getInt("rank_mode") == DisplayPrivacyService.PUBLIC_PROFILE),
                start, size);
        var tiers = memberships.find(rows.stream().filter(RankRow::publicProfile).map(RankRow::userId).toList());
        var items = rows.stream().map(row -> {
            Map<String, Object> item = new LinkedHashMap<>();
            String safeName = BuyerPrivacy.maskPhone(row.nickname());
            item.put("nickname", row.publicProfile() ? safeName : mask(safeName));
            item.put("spend", row.spend());
            item.put("anonymous", !row.publicProfile());
            if (row.publicProfile()) {
                item.put("userId", Long.toString(row.userId()));
                item.put("avatar", BuyerPrivacy.publicAvatar(row.avatar()));
                var tier = tiers.get(row.userId());
                if (tier != null) item.put("customerMembership", tier.forPublic());
            }
            return item;
        }).toList();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", true);
        result.put("period", "MONTH");
        result.put("items", items);
        return result;
    }

    private record RankRow(long userId, String nickname, String avatar, BigDecimal spend, boolean publicProfile) {}

    /** 仅展示近 30 天内符合状态且商品仍上架的订单，使用独立的购买动态同意设置。 */
    public PurchaseFeedResponse feed(int limit) {
        if (!enabled("display.purchase_feed.enabled")) return new PurchaseFeedResponse(false, List.of());
        int size = Math.max(1, Math.min(limit, 20));
        LocalDateTime now = LocalDateTime.now();
        var rows = jdbc.query("""
                SELECT CASE WHEN u.is_guest=0 THEN u.nickname END AS nickname,
                       o.product_id, o.product_name, COALESCE(MAX(p.paid_at),o.created_at) AS purchased_at
                FROM `order` o
                JOIN `user` u ON u.id=o.user_id AND u.status=1 AND u.deleted=0
                JOIN product prod ON prod.id=o.product_id AND prod.status=1 AND prod.deleted=0
                LEFT JOIN display_privacy dp ON dp.user_id=u.id
                LEFT JOIN payment p ON p.order_id=o.id AND p.user_id=o.user_id AND p.biz_type='ORDER' AND p.status='PAID'
                WHERE COALESCE(dp.purchase_feed_consent,1)=1 AND o.deleted=0
                  AND o.status IN ('PAID','ASSIGNED','ACCEPTED','WAITING_TEAMMATE','IN_PROGRESS','COMPLETED','CONFIRMED','REVIEWED')
                GROUP BY o.id,o.product_id,o.product_name,o.created_at,u.is_guest,u.nickname
                HAVING COALESCE(MAX(p.paid_at),o.created_at) BETWEEN ? AND ?
                ORDER BY purchased_at DESC,o.id DESC LIMIT ?
                """, (rs, i) -> {
            String nickname = feedNickname(rs.getString("nickname"));
            // Consent covers masked text and product only. Never read an avatar or reuse rank consent.
            return new PurchaseFeedItem(rs.getString("product_id"), BuyerPrivacy.maskPhone(rs.getString("product_name")),
                    nickname, rs.getTimestamp("purchased_at").toInstant().truncatedTo(java.time.temporal.ChronoUnit.MINUTES).toEpochMilli());
        }, now.minusDays(30), now, size);
        return new PurchaseFeedResponse(true, rows);
    }

    private static String feedNickname(String nickname) {
        String safe = BuyerPrivacy.maskPhone(nickname);
        if (safe == null || safe.isBlank()) return "匿名玩家";
        int initial = safe.strip().codePointAt(0);
        return Character.isLetter(initial) ? new String(Character.toChars(initial)) + "**" : "匿名玩家";
    }

    private boolean enabled(String key) {
        return "true".equalsIgnoreCase(configs.getConfigValue(key, "false"));
    }

    private Map<String, Object> disabled() {
        return Map.of("enabled", false, "items", List.of());
    }

    public static String mask(String value) {
        if (value == null || value.isBlank()) return "匿名玩家";
        int length = value.codePointCount(0, value.length());
        if (length <= 1) return value + "**";
        return value.substring(0, value.offsetByCodePoints(0, 1)) + "**";
    }
}
