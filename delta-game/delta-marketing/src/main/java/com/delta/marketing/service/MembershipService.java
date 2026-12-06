package com.delta.marketing.service;

import com.delta.common.membership.MembershipTierRules;
import com.delta.common.membership.CustomerMembershipQuery;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Customer membership tier calculation. */
@Service
@RequiredArgsConstructor
public class MembershipService {
    private final JdbcTemplate jdbc;
    private final SysConfigService configs;

    public Map<String, Object> current(Long userId) {
        if (!"true".equalsIgnoreCase(configs.getConfigValue("membership.enabled", "false")))
            return Map.of("enabled", false, "tier", Map.of(), "netSpend", BigDecimal.ZERO);
        var account = new CustomerMembershipQuery(jdbc).account(userId);
        BigDecimal net = account.netSpend();
        List<MembershipTierRules.Tier> tiers = MembershipTierRules.parseStrict(
                configs.getConfigValue("membership.tiers", MembershipTierRules.DEFAULT_TIERS_JSON));
        var current = account.effective(tiers);
        var next = tiers.stream().filter(t -> t.rank() > current.rank() && t.minSpend().compareTo(net) > 0)
                .findFirst().orElse(null);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", true);
        result.put("netSpend", net);
        result.put("tier", current);
        result.put("nextTier", next);
        result.put("nextThreshold", next == null ? null : next.minSpend());
        result.put("tiers", tiers.stream().filter(t -> Boolean.TRUE.equals(t.enabled())).toList());
        return result;
    }
}
