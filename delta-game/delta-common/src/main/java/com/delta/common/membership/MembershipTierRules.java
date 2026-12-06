package com.delta.common.membership;

import com.alibaba.fastjson2.JSON;
import com.delta.common.exception.BusinessException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Strict boundary for the tenant-editable membership JSON. */
public final class MembershipTierRules {
    private static final BigDecimal MAX_THRESHOLD = new BigDecimal("100000000.00");
    private static final Pattern ICON_KEY = Pattern.compile("lv[1-8]");
    private static final Set<String> LUXURY_ICON_KEYS = Set.of(
            "eclipse_crown", "immortal_halo", "jade_totem", "celestial_orb",
            "crown", "diamond", "phoenix", "dragon",
            "flame", "wings", "lotus", "gem",
            "lightning", "star", "shield", "sword",
            "trident", "medal", "trophy", "spark"
    );
    // Match the public file handler, excluding audio and private media.
    private static final Pattern ICON_PATH = Pattern.compile(
            "/file/(?:(?<tenant>[a-z0-9][a-z0-9-]{0,47})/)?\\d{4}/\\d{2}/\\d{2}/[a-fA-F0-9-]{32,36}\\.(?i:png|jpe?g|gif|webp)");
    private static final int DEFAULT_ICON_SIZE = 18;
    public static final String DEFAULT_TIERS_JSON = "[{\"code\":\"NORMAL\",\"name\":\"普通会员\",\"minSpend\":0,\"discountRate\":1},{\"code\":\"SILVER\",\"name\":\"白银会员\",\"minSpend\":500,\"discountRate\":0.98},{\"code\":\"GOLD\",\"name\":\"黄金会员\",\"minSpend\":2000,\"discountRate\":0.95}]";
    private MembershipTierRules() {}

    public record Tier(String code, String name, BigDecimal minSpend, BigDecimal discountRate,
                       Integer rank, String iconKey, String iconUrl, Integer iconSize, Boolean enabled) {
        public Tier(String code, String name, BigDecimal minSpend, BigDecimal discountRate) {
            this(code, name, minSpend, discountRate, null, null, null, null, true);
        }
    }

    // membership.tiers is keyed by normalized code, not by a database row or its mutable rank.
    // Use the first 52 SHA-256 bits: deterministic on all runtimes, exactly representable by JS.
    public static long levelId(String code) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(code.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            return 1 + (java.nio.ByteBuffer.wrap(digest).getLong() >>> 12);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** 手动指定的等级仍在可用档位中时优先采用，否则按累计净消费匹配门槛。 */
    public static Tier effective(List<Tier> tiers, BigDecimal net, Long override) {
        Tier chosen = tiers.get(0);
        for (Tier tier : tiers) {
            if (override != null && levelId(tier.code()) == override) return tier;
            if (net.compareTo(tier.minSpend()) >= 0) chosen = tier;
        }
        return chosen;
    }

    public static List<Tier> parseStrict(String raw) {
        return withDefaultIcons(parseEditable(raw)).stream().filter(t -> !Boolean.FALSE.equals(t.enabled())).toList();
    }

    public static List<Tier> withDefaultIcons(List<Tier> tiers) {
        return tiers.stream().map(tier -> tier.iconKey() != null ? tier : new Tier(
                tier.code(), tier.name(), tier.minSpend(), tier.discountRate(), tier.rank(),
                "lv" + Math.min(tier.rank(), 8), tier.iconUrl(), tier.iconSize(), tier.enabled())).toList();
    }

    /** Preserves a missing icon key to keep automatic badges tied to the sorted ordinal. */
    public static List<Tier> parseEditable(String raw) {
        List<Tier> tiers;
        try {
            tiers = JSON.parseArray(raw, Tier.class);
        } catch (Exception error) {
            throw invalid("会员等级规则不是有效 JSON");
        }
        if (tiers == null || tiers.isEmpty() || tiers.size() > 20)
            throw invalid("会员等级数量须为 1 至 20 个");
        List<Tier> normalized = new ArrayList<>(tiers.size());
        Set<String> codes = new HashSet<>();
        Set<Long> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (Tier source : tiers) {
            if (source == null) throw invalid("会员等级不能为空");
            String code = source.code() == null ? "" : source.code().trim().toUpperCase(Locale.ROOT);
            String name = source.name() == null ? "" : source.name().trim();
            if (!code.matches("[A-Z][A-Z0-9_]{0,31}")) throw invalid("会员等级编码须为 1 至 32 位大写字母、数字或下划线");
            if (name.isEmpty() || name.length() > 30) throw invalid("会员等级名称须为 1 至 30 个字符");
            if (!codes.add(code) || !ids.add(levelId(code)) || !names.add(name)) throw invalid("会员等级编码和名称不能重复");
            BigDecimal threshold = source.minSpend() == null ? BigDecimal.ZERO : source.minSpend();
            BigDecimal rate = source.discountRate();
            if (threshold.signum() < 0 || threshold.compareTo(MAX_THRESHOLD) > 0 || threshold.scale() > 2)
                throw invalid("会员累计消费门槛须为 0 至 100000000 元，最多两位小数");
            if (rate == null || rate.signum() <= 0 || rate.compareTo(BigDecimal.ONE) > 0)
                throw invalid("会员折扣率须大于 0 且不超过 1");
            String iconKey = blankToNull(source.iconKey());
            if (iconKey != null && !isValidIconKey(iconKey))
                throw invalid("会员内置图标须为有效内置预设");
            String iconUrl = blankToNull(source.iconUrl());
            if (iconUrl != null) iconTenant(iconUrl);
            int iconSize = source.iconSize() == null ? DEFAULT_ICON_SIZE : source.iconSize();
            if (iconSize < 14 || iconSize > 40) throw invalid("会员图标尺寸须为 14 至 40 px");
            normalized.add(new Tier(code, name, threshold.setScale(2), rate, null, iconKey, iconUrl, iconSize, !Boolean.FALSE.equals(source.enabled())));
        }
        normalized.sort(Comparator.comparing(Tier::minSpend));
        if (normalized.get(0).minSpend().signum() != 0) throw invalid("最低会员等级门槛必须为 0 元");
        if (Boolean.FALSE.equals(normalized.get(0).enabled())) throw invalid("基础会员等级不能停用");
        for (int i = 1; i < normalized.size(); i++) {
            if (normalized.get(i).minSpend().compareTo(normalized.get(i - 1).minSpend()) <= 0)
                throw invalid("会员累计消费门槛必须逐级递增");
            if (normalized.get(i).discountRate().compareTo(normalized.get(i - 1).discountRate()) > 0)
                throw invalid("会员等级越高，折扣率不能高于上一等级");
        }
        for (int i = 0; i < normalized.size(); i++) {
            Tier tier = normalized.get(i);
            normalized.set(i, new Tier(tier.code(), tier.name(), tier.minSpend(), tier.discountRate(),
                    i + 1, tier.iconKey(), tier.iconUrl(), tier.iconSize(), tier.enabled()));
        }
        return List.copyOf(normalized);
    }

    /** Returns null for a historical media path without an explicit tenant segment. */
    public static String iconTenant(String path) {
        var match = ICON_PATH.matcher(path);
        if (!match.matches()) throw invalid("会员图标须使用本站公开图片");
        return match.group("tenant");
    }

    public static boolean isValidIconKey(String key) {
        return key != null && (ICON_KEY.matcher(key).matches() || LUXURY_ICON_KEYS.contains(key));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(400, message);
    }
}
