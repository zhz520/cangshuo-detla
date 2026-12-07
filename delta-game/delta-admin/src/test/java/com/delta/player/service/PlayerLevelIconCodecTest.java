package com.delta.player.service;

import com.delta.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlayerLevelIconCodecTest {

    @Test
    void validatesBuiltInPresetsAndCustomUrls() {
        var preset = PlayerLevelIconCodec.normalize("crown", null);
        assertThat(preset.iconPreset()).isEqualTo("crown");
        assertThat(preset.iconUrl()).isEmpty();

        for (String mythic : java.util.List.of(
                "crest_shield", "crest_medal", "crest_star", "crest_diamond",
                "crest_trophy", "crest_laurel", "crest_crown", "crest_prism",
                "eclipse_crown", "immortal_halo", "jade_totem", "celestial_orb")) {
            var normalized = PlayerLevelIconCodec.normalize(mythic, null);
            assertThat(normalized.iconPreset()).isEqualTo(mythic);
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
                "https://cdn.example.com/file/%2eprivate/secret.png")) {
            assertThatThrownBy(() -> PlayerLevelIconCodec.normalize("custom", path))
                    .isInstanceOf(BusinessException.class);
        }
    }
}
