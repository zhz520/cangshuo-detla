package com.delta.admin;

import com.delta.common.membership.MembershipTierRules;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MembershipTierRulesTest {
    @Test
    void validRulesAreNormalizedInAscendingThresholdOrder() {
        var tiers = MembershipTierRules.parseStrict("["
                + "{\"code\":\"GOLD\",\"name\":\"黄金\",\"minSpend\":2000,\"discountRate\":0.95},"
                + "{\"code\":\"NORMAL\",\"name\":\"普通\",\"minSpend\":0,\"discountRate\":1}]");
        assertThat(tiers).extracting(MembershipTierRules.Tier::code).containsExactly("NORMAL", "GOLD");
    }

    @Test
    void missingZeroTierOrDuplicateThresholdIsRejected() {
        assertThatThrownBy(() -> MembershipTierRules.parseStrict(
                "[{\"code\":\"SILVER\",\"name\":\"白银\",\"minSpend\":100,\"discountRate\":0.98}]"))
                .hasMessageContaining("必须为 0");
        assertThatThrownBy(() -> MembershipTierRules.parseStrict(
                "[{\"code\":\"A\",\"name\":\"甲\",\"minSpend\":0,\"discountRate\":1},"
                        + "{\"code\":\"B\",\"name\":\"乙\",\"minSpend\":0,\"discountRate\":0.9}]"))
                .hasMessageContaining("逐级递增");
    }

    @Test
    void invalidDiscountOrDuplicateCodeIsRejected() {
        assertThatThrownBy(() -> MembershipTierRules.parseStrict(
                "[{\"code\":\"A\",\"name\":\"甲\",\"minSpend\":0,\"discountRate\":0}]"))
                .hasMessageContaining("折扣率");
        assertThatThrownBy(() -> MembershipTierRules.parseStrict(
                "[{\"code\":\"A\",\"name\":\"甲\",\"minSpend\":0,\"discountRate\":1},"
                        + "{\"code\":\"A\",\"name\":\"乙\",\"minSpend\":100,\"discountRate\":0.9}]"))
                .hasMessageContaining("不能重复");
    }

    @Test
    void higherTierCannotWorsenTheDiscount() {
        assertThatThrownBy(() -> MembershipTierRules.parseStrict(
                "[{\"code\":\"NORMAL\",\"name\":\"普通\",\"minSpend\":0,\"discountRate\":0.95},"
                        + "{\"code\":\"GOLD\",\"name\":\"黄金\",\"minSpend\":1000,\"discountRate\":1}]"))
                .isInstanceOfSatisfying(com.delta.common.exception.BusinessException.class,
                        error -> assertThat(error.getMessage()).contains("折扣率不能高于"));
    }

    @Test
    void rankedDefaultsUseEightIconsWithoutLimitingTheNumberOfTiers() {
        String json = java.util.stream.IntStream.range(0, 10).mapToObj(i -> 9 - i)
                .map(i -> String.format("{\"code\":\"TIER_%d\",\"name\":\"等级%d\",\"minSpend\":%d,\"discountRate\":1,\"rank\":88}", i, i, i))
                .collect(java.util.stream.Collectors.joining(",", "[", "]"));
        var tiers = MembershipTierRules.parseStrict(json);
        assertThat(tiers).extracting(MembershipTierRules.Tier::rank).containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        assertThat(tiers).extracting(MembershipTierRules.Tier::iconKey)
                .containsExactly("lv1", "lv2", "lv3", "lv4", "lv5", "lv6", "lv7", "lv8", "lv8", "lv8");
    }

    @Test
    void acceptsLuxuryAnimatedBuiltInIconKeys() {
        var tiers = MembershipTierRules.parseStrict("["
                + "{\"code\":\"T1\",\"name\":\"凡蛊\",\"minSpend\":0,\"discountRate\":1,\"iconKey\":\"jade_totem\"},"
                + "{\"code\":\"T2\",\"name\":\"仙尊\",\"minSpend\":1000,\"discountRate\":0.95,\"iconKey\":\"eclipse_crown\"},"
                + "{\"code\":\"T3\",\"name\":\"大爱\",\"minSpend\":5000,\"discountRate\":0.93,\"iconKey\":\"immortal_halo\"},"
                + "{\"code\":\"T4\",\"name\":\"沧溟\",\"minSpend\":9000,\"discountRate\":0.9,\"iconKey\":\"celestial_orb\"}]");
        assertThat(tiers).extracting(MembershipTierRules.Tier::iconKey)
                .containsExactly("jade_totem", "eclipse_crown", "immortal_halo", "celestial_orb");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "\"iconKey\":\"lv9\"", "\"iconSize\":13", "\"iconSize\":41",
            "\"iconUrl\":\"https://example.invalid/icon.png\"", "\"iconUrl\":\"/file/private/wxpay/key.png\"",
            "\"iconUrl\":\"/file/../2026/01/01/0123456789abcdef0123456789abcdef.png\""
    })
    void rejectsUnsafeBadgeSettings(String field) {
        assertThatThrownBy(() -> MembershipTierRules.parseStrict(
                "[{\"code\":\"A\",\"name\":\"甲\",\"minSpend\":0,\"discountRate\":1," + field + "}]"))
                .isInstanceOf(com.delta.common.exception.BusinessException.class);
    }
}
