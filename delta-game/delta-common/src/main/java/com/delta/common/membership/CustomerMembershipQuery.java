package com.delta.common.membership;

import com.alibaba.fastjson2.JSON;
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

/** Only accepts customer IDs obtained from an already authorized read, never directly from a request. */
@Service
public class CustomerMembershipQuery {
    private final NamedParameterJdbcTemplate jdbc;

    public CustomerMembershipQuery(JdbcTemplate jdbc) {
        // Use the request's routing datasource for BOTH rules and spend; don't cache across requests.
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    public Map<Long, CustomerMembership> find(Collection<Long> customerIds) {
        List<Long> ids = customerIds.stream().filter(Objects::nonNull).filter(id -> id > 0).distinct().toList();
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

    private static List<CustomerMembership> displayTiers(String raw) {
        var tiers = MembershipTierRules.parseStrict(raw);
        // Map the normalized contract, including any display fields supplied by Tier. Never read
        // icon values from the unvalidated input. Threshold order is the one-based display rank.
        return java.util.stream.IntStream.range(0, tiers.size()).mapToObj(i -> {
            var tier = tiers.get(i);
            var display = JSON.parseObject(JSON.toJSONString(tier));
            return new CustomerMembership(tier.code(), tier.name(), tier.minSpend(), tier.discountRate(), i + 1,
                    display.getString("iconKey"), display.getString("iconUrl"), display.getInteger("iconSize"));
        }).toList();
    }
}
