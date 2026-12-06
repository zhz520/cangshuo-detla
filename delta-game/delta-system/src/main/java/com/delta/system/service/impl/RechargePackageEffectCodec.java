package com.delta.system.service.impl;

import com.delta.system.dto.RechargePackage;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** 余额充值套餐 10 种内置视觉档位与安全自定义 CSS 校验器。 */
public final class RechargePackageEffectCodec {
    public static final String EFFECTS_CONTENT_KEY = "wallet_recharge_package_effects";
    public static final int MAX_CUSTOM_CSS_LENGTH = 2000;
    public static final int MAX_BADGE_LENGTH = 16;
    public static final int MAX_SUBTITLE_LENGTH = 40;

    /** 从低档到高档内置 10 种高级视觉档位，另支持 custom 自定义样式代码。 */
    public static final List<String> BUILTIN_PRESETS = List.of(
            "pearl-mist",       // 1档：珠光白瓷
            "slate-silk",       // 2档：雾岩丝绸
            "frost-glass",      // 3档：冰晶琉璃
            "azure-metal",      // 4档：蔚蓝钛金
            "emerald-jade",     // 5档：翠玉流光
            "amethyst-aura",    // 6档：紫晶星辉
            "rose-champagne",   // 7档：玫瑰香槟
            "obsidian-gold",    // 8档：黑曜鎏金
            "crimson-carbon",   // 9档：曜红碳纤
            "celestial-prism"   // 10档：穹顶棱镜
    );
    private static final Set<String> ALLOWED_PRESETS = Set.of(
            "pearl-mist", "slate-silk", "frost-glass", "azure-metal", "emerald-jade",
            "amethyst-aura", "rose-champagne", "obsidian-gold", "crimson-carbon", "celestial-prism",
            "custom"
    );

    private static final Pattern DECLARATION = Pattern.compile(
            "\\s*(--rc-(?:bg|border|text|muted|accent|glow))\\s*:\\s*([A-Za-z0-9#.%(),+\\-\\s]+)");
    private static final Pattern FUNCTION = Pattern.compile("([A-Za-z][A-Za-z0-9-]*)\\s*\\(");
    private static final Set<String> SAFE_FUNCTIONS = Set.of("rgb", "rgba", "hsl", "hsla",
            "linear-gradient", "radial-gradient", "conic-gradient");

    private RechargePackageEffectCodec() {}

    public static String normalizePreset(String raw, int index, int total) {
        if (raw != null && !raw.isBlank()) {
            String key = raw.trim().toLowerCase(Locale.ROOT);
            if (ALLOWED_PRESETS.contains(key)) return key;
        }
        if (total <= 1) return "pearl-mist";
        if (total == 2) return index == 0 ? "pearl-mist" : "obsidian-gold";
        if (total == 3) return index == 0 ? "pearl-mist" : (index == 1 ? "azure-metal" : "obsidian-gold");
        int mapped = Math.min(BUILTIN_PRESETS.size() - 1,
                Math.max(0, (int) Math.round((double) index * (BUILTIN_PRESETS.size() - 1) / Math.max(1, total - 1))));
        return BUILTIN_PRESETS.get(mapped);
    }

    public static String normalizeText(String raw, int maxLen) {
        if (raw == null) return "";
        String trimmed = raw.trim().replaceAll("[\\r\\n\\t]+", " ");
        return trimmed.length() > maxLen ? trimmed.substring(0, maxLen) : trimmed;
    }

    /** Only card color/shadow variables are accepted; never accept selectors, CSS rules or external resources. */
    public static String sanitizeCss(String raw) {
        if (raw == null) return "";
        if (raw.length() > MAX_CUSTOM_CSS_LENGTH) {
            throw new IllegalArgumentException("自定义特效代码不能超过 " + MAX_CUSTOM_CSS_LENGTH + " 个字符");
        }
        String cleaned = raw.replaceAll("(?s)/\\*.*?\\*/", " ").trim();
        var safe = new java.util.ArrayList<String>();
        for (String entry : cleaned.split(";")) {
            if (entry.isBlank()) continue;
            var declaration = DECLARATION.matcher(entry);
            if (!declaration.matches() || declaration.group(2).isBlank()) throw invalidCss();
            String value = declaration.group(2).trim();
            var functions = FUNCTION.matcher(value);
            int functionCount = 0;
            while (functions.find()) {
                if (!SAFE_FUNCTIONS.contains(functions.group(1).toLowerCase(Locale.ROOT))) throw invalidCss();
                functionCount++;
            }
            int depth = 0;
            for (char ch : value.toCharArray()) {
                if (ch == '(') { depth++; functionCount--; }
                if (ch == ')' && --depth < 0) throw invalidCss();
            }
            if (depth != 0 || functionCount != 0) throw invalidCss();
            safe.add(declaration.group(1) + ": " + value + ";");
        }
        return String.join("\n", safe);
    }

    private static IllegalArgumentException invalidCss() {
        return new IllegalArgumentException("只允许套餐卡片的颜色、渐变和阴影变量，不支持选择器、规则或外链");
    }

    public static RechargePackage coreOnly(RechargePackage source) {
        RechargePackage core = new RechargePackage();
        core.setId(source.getId());
        core.setName(source.getName());
        core.setAmount(source.getAmount());
        core.setBonus(source.getBonus());
        core.setEnabled(source.getEnabled());
        core.setSort(source.getSort());
        return core;
    }

    public record EffectMeta(String effectPreset, String badgeText, String subtitle, String customCss) {}
}
