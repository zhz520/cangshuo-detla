package com.delta.system.service.config;

import com.delta.common.exception.BusinessException;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Stream;

/** The same seven settings drive admin defaults, writes and the tenant's public /site and bootstrap reads. */
public enum BannerSetting {
    FIT("banner_image_fit", "图片适应方式", "select", "cover", "contain", "fill", "auto"),
    RATIO("banner_aspect_ratio", "容器宽高比", "select", "2.35/1", "16/9", "2/1", "3/1", "4/3"),
    TRANSITION("banner_transition", "切换方式", "select", "slide", "fade", "card"),
    AUTOPLAY("banner_autoplay", "自动播放", "boolean", "true", "false"),
    INTERVAL("banner_interval_ms", "播放间隔（毫秒）", "number", "4500"),
    LOOP("banner_loop", "循环播放", "boolean", "true", "false"),
    INDICATORS("banner_indicators_visible", "显示指示点", "boolean", "true", "false");

    private final String key;
    private final String label;
    private final String type;
    private final String fallback;
    private final Set<String> allowed;

    BannerSetting(String key, String label, String type, String fallback, String... otherValues) {
        this.key = key;
        this.label = label;
        this.type = type;
        this.fallback = fallback;
        this.allowed = Set.copyOf(Stream.concat(Stream.of(fallback), Arrays.stream(otherValues)).toList());
    }

    public String key() { return key; }

    void ensure(MissingConfigDefaults defaults) {
        defaults.ensure(key, label, fallback, type, "站点配置", "");
    }

    private boolean accepts(String value) {
        if (value == null) return false;
        if (this != INTERVAL) return allowed.contains(value);
        if (!value.matches("[1-9][0-9]{3,4}")) return false;
        int ms = Integer.parseInt(value);
        return ms >= 2000 && ms <= 15000;
    }

    public String read(String value) { return accepts(value) ? value : fallback; }

    String validate(String value) {
        if (!accepts(value)) throw new BusinessException(400, "轮播" + label + "无效");
        return value;
    }
}
