package com.delta.player.service;

import com.delta.common.exception.BusinessException;
import com.delta.common.tenant.TenantContext;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlayerLevelIconCodecTest {

    @Test
    void validatesBuiltInPresetsAndCustomUrls() {
        var preset = PlayerLevelIconCodec.normalize("crown", null);
        assertThat(preset.iconPreset()).isEqualTo("crown");
        assertThat(preset.iconUrl()).isEmpty();

        assertThat(PlayerLevelIconCodec.BUILTIN_PRESETS).hasSize(28).doesNotHaveDuplicates();
        for (String key : PlayerLevelIconCodec.BUILTIN_PRESETS) {
            var normalized = PlayerLevelIconCodec.normalize(key, null);
            assertThat(normalized.iconPreset()).isEqualTo(key);
            assertThat(normalized.iconUrl()).isEmpty();
        }

        var custom = PlayerLevelIconCodec.normalize("custom", "/file/level-icon.png");
        assertThat(custom.iconPreset()).isEqualTo("custom");
        assertThat(custom.iconUrl()).isEqualTo("/file/level-icon.png");

        var customWithoutPreset = PlayerLevelIconCodec.normalize("", "https://cdn.example.com/icon.webp");
        assertThat(customWithoutPreset.iconPreset()).isEqualTo("custom");
        assertThat(customWithoutPreset.iconUrl()).isEqualTo("https://cdn.example.com/icon.webp");

        var cleared = PlayerLevelIconCodec.normalize("", "");
        assertThat(cleared.iconPreset()).isEmpty();
        assertThat(cleared.iconUrl()).isEmpty();
    }

    @Test
    void rejectsUnsafeCustomIconUrlsAndUnknownPresets() {
        assertThatThrownBy(() -> PlayerLevelIconCodec.normalize("not_a_real_icon", null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> PlayerLevelIconCodec.normalize("custom", ""))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> PlayerLevelIconCodec.normalize("custom", "/file/.private/secret.png"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> PlayerLevelIconCodec.normalize("custom", "javascript:alert(1)"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> PlayerLevelIconCodec.normalize("custom", "http://insecure.example.com/a.png"))
                .isInstanceOf(BusinessException.class);
        for (String path : java.util.List.of("/file/../other.png", "/file/%2e%2E/other.png",
                "/file/%252Eprivate/secret.png", "/file/tenant/.PRIVATE/secret.png",
                "/file/.private%2Fsecret.png", "/file/.private;/secret.png",
                "https://cdn.example.com/file/%2eprivate/secret.png", "https://cdn.example.com/%46ile/p.png",
                "https://user@cdn.example.com/p.png", "https://cdn.example.com/icons/%ff.png",
                "https://cdn.example.com/icons/../p.png")) {
            assertThatThrownBy(() -> PlayerLevelIconCodec.normalize("custom", path))
                    .isInstanceOf(BusinessException.class);
        }
    }

    @Test
    void keepsTenantOwnershipServerSide() {
        try (var ignored = TenantContext.open("site-a")) {
            assertThat(PlayerLevelIconCodec.normalizeUrl("/file/site-a/2026/12/07/crest.PNG"))
                    .isEqualTo("/file/site-a/2026/12/07/crest.PNG");
            for (String path : java.util.List.of("/file/site-b/2026/12/07/crest.PNG",
                    "/file/2026/12/07/crest.png", "/file/crest.png")) {
                assertThatThrownBy(() -> PlayerLevelIconCodec.normalizeUrl(path)).isInstanceOf(BusinessException.class);
            }
        }
    }
}
