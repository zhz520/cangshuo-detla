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

        Map<String, String> config = new HashMap<>();
        jdbc.query("""
                SELECT config_key, config_value FROM sys_config
                WHERE config_key IN ('membership.enabled','membership.tiers')
                """, rs -> { config.put(rs.getString("config_key"), rs.getString("config_value")); });
        if (!"true".equalsIgnoreCase(config.get("membership.enabled"))) return Collections.emptyMap();

        List<CustomerMembership> tiers;
        try {
            tiers = displayTiers(config.getOrDefault("membership.tiers", MembershipTierRules.DEFAULT_TIERS_JSON));
        } catch (BusinessException invalidRules) {
            // An invalid optional display configuration must not block an order, refund or chat read.
            return Collections.emptyMap();
        }

        Map<Long, CustomerMembership> result = new HashMap<>();
        jdbc.query("""
                SELECT u.id, COALESCE(s.net, 0) AS net
                FROM `user` u
                LEFT JOIN (
                    SELECT o.user_id, SUM(COALESCE(p.amount,0)-COALESCE(p.refund_amount,0)) AS net
                    FROM `order` o JOIN payment p ON p.order_id=o.id
                    WHERE o.user_id IN (:ids) AND p.status IN ('PAID','REFUNDED')
                    GROUP BY o.user_id
                ) s ON s.user_id=u.id
                WHERE u.id IN (:ids) AND u.deleted=0 AND COALESCE(u.is_guest,0)=0
                """, Map.of("ids", ids), rs -> {
            BigDecimal net = rs.getBigDecimal("net");
            CustomerMembership chosen = tiers.get(0);
            for (CustomerMembership tier : tiers) {
                if (net.compareTo(tier.minSpend()) < 0) break;
                chosen = tier;
            }
            result.put(rs.getLong("id"), chosen);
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

    private static List<CustomerMembership> displayTiers(String raw) {
        return MembershipTierRules.parseStrict(raw).stream()
                .map(tier -> new CustomerMembership(tier.code(), tier.name(), tier.minSpend(),
                        tier.discountRate(), tier.rank(), tier.iconKey(), tier.iconUrl(), tier.iconSize()))
                .toList();
    }
}
