package com.delta.governance.service;

import com.delta.common.customer.BuyerPrivacy;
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

    public Map<String, Object> spending(int limit) {
        if (!enabled("display.spend_rank.enabled")) return disabled();
        int size = Math.max(1, Math.min(limit, 50));
        LocalDateTime start = LocalDate.now().withDayOfMonth(1).atStartOfDay();
        var rows = jdbc.query(
                "SELECT u.id,u.nickname,u.avatar,COALESCE(dp.spend_rank_visible,1) rank_mode," +
                        "SUM(COALESCE(p.amount,0)-COALESCE(p.refund_amount,0)) spend " +
                        "FROM payment p JOIN `order` o ON o.id=p.order_id JOIN `user` u ON u.id=o.user_id " +
                        "LEFT JOIN display_privacy dp ON dp.user_id=u.id " +
                        "WHERE p.status IN ('PAID','REFUNDED') AND p.paid_at>=? AND COALESCE(u.is_guest,0)=0 " +
                        "AND u.status=1 AND u.deleted=0 AND COALESCE(dp.spend_rank_visible,1) IN (1,2) " +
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

    public Map<String, Object> feed(int limit) {
        if (!enabled("display.purchase_feed.enabled")) return disabled();
        int size = Math.max(1, Math.min(limit, 30));
        LocalDateTime since = LocalDateTime.now().minusHours(24);
        List<Map<String, Object>> rows = jdbc.query(
                "SELECT u.nickname,o.product_name FROM `order` o JOIN `user` u ON u.id=o.user_id " +
                        "JOIN display_privacy dp ON dp.user_id=u.id AND dp.purchase_feed_consent=1 " +
                        "WHERE COALESCE(u.deleted,0)=0 AND o.status IN ('PAID','ASSIGNED','ACCEPTED','WAITING_TEAMMATE','IN_PROGRESS','COMPLETED','CONFIRMED','REVIEWED') " +
                        "AND COALESCE(u.is_guest,0)=0 AND o.created_at>=? ORDER BY o.created_at DESC LIMIT ?",
                (row, index) -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("nickname", mask(row.getString(1)));
                    item.put("product_name", row.getString(2));
                    return item;
                }, since, size);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", true);
        result.put("items", rows);
        return result;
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
