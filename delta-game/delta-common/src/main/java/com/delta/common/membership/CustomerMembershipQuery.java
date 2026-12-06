package com.delta.common.membership;

import com.delta.common.exception.BusinessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Only accepts customer IDs obtained from an already authorized read, never directly from a request. */
@Service
public class CustomerMembershipQuery {
    private final NamedParameterJdbcTemplate jdbc;

    public CustomerMembershipQuery(JdbcTemplate jdbc) {
        // Use the request's routing datasource for BOTH rules and spend; don't cache across requests.
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    public Map<Long, CustomerMembership> find(Collection<Long> customerIds) {
        List<Long> ids = validIds(customerIds);
        if (ids.isEmpty()) return Collections.emptyMap();

        // A missing tenant is an authorization failure, not an invalid optional badge rule.
        var raw = enabledRules();
        if (raw == null) return Map.of();
        List<MembershipTierRules.Tier> tiers;
        try {
            tiers = MembershipTierRules.parseStrict(raw);
        } catch (BusinessException invalidRules) {
            // Optional badges must not block authorized order, refund or chat reads.
            return Map.of();
        }
        Map<Long, CustomerMembership> result = new HashMap<>();
        facts(ids).forEach((id, fact) -> result.put(id, badge(fact.effective(tiers))));
        return result;
    }

    /** Retain the stored setting in staff lists even when the site disables benefits. */
    public Map<Long, Long> storedOverrides(Collection<Long> customerIds) {
        var ids = validIds(customerIds);
        Map<Long, Long> result = new HashMap<>();
        if (!ids.isEmpty()) jdbc.query("""
                SELECT id, manual_membership_level_id FROM `user` WHERE id IN (:ids) AND deleted=0
                AND COALESCE(is_guest,0)=0 AND manual_membership_level_id IS NOT NULL
                """, Map.of("ids", ids), rs -> { result.put(rs.getLong(1), rs.getLong(2)); });
        return result;
    }

    public List<MembershipTierRules.Tier> enabledTiers() {
        var raw = enabledRules();
        return raw == null ? List.of() : MembershipTierRules.parseStrict(raw);
    }

    private String enabledRules() {
        Map<String, String> config = new HashMap<>();
        jdbc.query("""
                SELECT config_key, config_value FROM sys_config
                WHERE config_key IN ('membership.enabled','membership.tiers')
                """, rs -> { config.put(rs.getString("config_key"), rs.getString("config_value")); });
        if (!"true".equalsIgnoreCase(config.get("membership.enabled"))) return null;
        return config.getOrDefault("membership.tiers", MembershipTierRules.DEFAULT_TIERS_JSON);
    }

    public record Facts(Long manualLevelId, BigDecimal netSpend) {
        public MembershipTierRules.Tier effective(List<MembershipTierRules.Tier> tiers) {
            return MembershipTierRules.effective(tiers, netSpend, manualLevelId);
        }
    }

    public Facts account(long userId) {
        return facts(List.of(userId)).getOrDefault(userId, new Facts(null, BigDecimal.ZERO));
    }

    /** 从当前租户计算累计实付减退款的净额，并读取人工等级；游客不参与会员计算。 */
    public Map<Long, Facts> facts(Collection<Long> customerIds) {
        var ids = validIds(customerIds);
        if (ids.isEmpty()) return Map.of();
        Map<Long, Facts> result = new HashMap<>();
        jdbc.query("""
                SELECT u.id, u.manual_membership_level_id, COALESCE(s.net, 0) AS net
                FROM `user` u
                LEFT JOIN (
                    SELECT o.user_id, SUM(COALESCE(p.amount,0)-COALESCE(p.refund_amount,0)) AS net
                    FROM `order` o JOIN payment p ON p.order_id=o.id
                    WHERE o.user_id IN (:ids) AND p.biz_type='ORDER' AND p.status IN ('PAID','REFUNDED')
                    GROUP BY o.user_id
                ) s ON s.user_id=u.id
                WHERE u.id IN (:ids) AND u.deleted=0 AND COALESCE(u.is_guest,0)=0
                """, Map.of("ids", ids), rs -> {
            result.put(rs.getLong("id"), new Facts(rs.getObject("manual_membership_level_id", Long.class),
                    rs.getBigDecimal("net")));
        });
        return result;
    }

    /** Identity opt-in/authorization is the caller's responsibility; only real current accounts can be linked. */
    public Set<Long> activeCustomerIds(Collection<Long> customerIds) {
        var ids = validIds(customerIds);
        if (ids.isEmpty()) return Set.of();
        return Set.copyOf(jdbc.queryForList("""
                SELECT id FROM `user`
                WHERE id IN (:ids) AND status=1 AND deleted=0 AND COALESCE(is_guest,0)=0
                """, Map.of("ids", ids), Long.class));
    }

    private static List<Long> validIds(Collection<Long> ids) {
        return ids.stream().filter(Objects::nonNull).filter(id -> id > 0).distinct().toList();
    }

    public static CustomerMembership badge(MembershipTierRules.Tier tier) {
        return new CustomerMembership(tier.code(), tier.name(), tier.minSpend(), tier.discountRate(), tier.rank(),
                tier.iconKey(), tier.iconUrl(), tier.iconSize());
    }
}
