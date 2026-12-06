package com.delta.system.service.impl;

import com.delta.system.dto.RechargePackage;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RechargePackageEffectCodecTest {

    @Test
    void supportsTenBuiltinPresetsPlusCustomAndDistributesDefaults() {
        assertThat(RechargePackageEffectCodec.BUILTIN_PRESETS).hasSize(10);
        for (String preset : RechargePackageEffectCodec.BUILTIN_PRESETS) {
            assertThat(RechargePackageEffectCodec.normalizePreset(preset.toUpperCase(), 0, 10))
                    .isEqualTo(preset);
        }
        assertThat(RechargePackageEffectCodec.normalizePreset("custom", 0, 3)).isEqualTo("custom");
        assertThat(RechargePackageEffectCodec.normalizePreset("unknown", 0, 3)).isEqualTo("pearl-mist");
        assertThat(RechargePackageEffectCodec.normalizePreset("", 1, 3)).isEqualTo("azure-metal");
        assertThat(RechargePackageEffectCodec.normalizePreset(null, 2, 3)).isEqualTo("obsidian-gold");
    }

    @Test
    void sanitizesCustomCssAndRejectsUnsafeDirectives() {
        String valid = "--rc-bg: linear-gradient(135deg, #0f172a, #1e293b);\n--rc-text: #f8fafc;\n--rc-glow: 0 18px 36px rgba(15, 23, 42, 0.28);";
        assertThat(RechargePackageEffectCodec.sanitizeCss("  " + valid + "\r\n")).isEqualTo(valid);

        for (String payload : new String[]{
                "</style><script>alert(1)</script>",
                "background: url(https://evil.example/x.png);",
                "@import url('https://evil.example/a.css');",
                "width: expression(alert(1));",
                "background: javascript:alert(1);",
                "background: \\75 rl(x);",
                "behavior: url(xss.htc);",
                "@media (min-width: 1px) { body { color: red; } }",
                ".rc-card + * { color: red; }",
                "--rc-bg: image-set('x' 1x);",
                "--rc-bg: var(--global-background);",
                "--rc-bg: red !important;",
                "--rc-glow: rgba(0,0,0,.5;",
                "--rc-text: red\0;"
        }) {
            assertThatThrownBy(() -> RechargePackageEffectCodec.sanitizeCss(payload))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        String tooLong = "color: #fff;".repeat(200);
        assertThatThrownBy(() -> RechargePackageEffectCodec.sanitizeCss(tooLong))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void coreOnlyDropsVisualFieldsToKeepSysConfigCompact() {
        RechargePackage pkg = new RechargePackage();
        pkg.setId("tier-10");
        pkg.setName("至尊档");
        pkg.setAmount(new BigDecimal("1000.00"));
        pkg.setBonus(new BigDecimal("150.00"));
        pkg.setEnabled(true);
        pkg.setSort(10);
        pkg.setEffectPreset("celestial-prism");
        pkg.setBadgeText("至尊限定");
        pkg.setSubtitle("高阶棱镜光效");
        pkg.setCustomCss("border-color: #f59e0b;");

        RechargePackage core = RechargePackageEffectCodec.coreOnly(pkg);
        assertThat(core.getId()).isEqualTo("tier-10");
        assertThat(core.getAmount()).isEqualByComparingTo("1000.00");
        assertThat(core.getEffectPreset()).isNull();
        assertThat(core.getBadgeText()).isNull();
        assertThat(core.getSubtitle()).isNull();
        assertThat(core.getCustomCss()).isNull();
    }
}
