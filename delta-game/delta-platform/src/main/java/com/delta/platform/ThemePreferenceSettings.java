package com.delta.platform;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.exception.BusinessException;
import com.delta.system.entity.SysConfig;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ThemePreferenceSettings {
    private final PlatformService platform;
    private final SysConfigService configs;
    static final String DARK_THEME = "dark";
    static final String USER_OPTIONS_KEY = "theme.user_switch_options";
    static final String USER_OPTIONS_DEFAULT = "default,dark";
    static final String USER_THEME_KEY = "theme.user_switch_enabled";
    static final String DEFAULT_THEME = "default";
    static final String NEUMORPHISM_THEME = "neumorphism";
    static final String ACTIVE_THEME_KEY = "theme.active_id";
    static final String THEME_FEATURE = "theme_neumorphism";
    static final List<String> SUPPORTED = List.of(DEFAULT_THEME, NEUMORPHISM_THEME, DARK_THEME);

    record Snapshot(String active, PlatformService.FeatureView theme, boolean userSwitchEnabled, List<String> userOptions) {}

    static Snapshot read(PlatformService platform, SysConfigService configs) {
        PlatformService.FeatureView theme = platform.features().stream()
                .filter(item -> THEME_FEATURE.equals(item.id())).findFirst().orElse(null);
        String stored = configs.getConfigValue(ACTIVE_THEME_KEY, DEFAULT_THEME);
        String active = stored;
        if (!SUPPORTED.contains(active) || (NEUMORPHISM_THEME.equals(active) && (theme == null || !theme.enabled()))) active = DEFAULT_THEME;

        return new Snapshot(active, theme, Boolean.parseBoolean(configs.getConfigValue(USER_THEME_KEY, "false")), userOptions(configs));
    }

    static List<String> userOptions(SysConfigService configs) {
        String stored = configs.getConfigValue(USER_OPTIONS_KEY, USER_OPTIONS_DEFAULT);
        var options = java.util.Arrays.stream((stored == null ? USER_OPTIONS_DEFAULT : stored).split(","))
                .filter(id -> DEFAULT_THEME.equals(id) || DARK_THEME.equals(id)).distinct().toList();
        return options.isEmpty() ? List.of(DEFAULT_THEME, DARK_THEME) : options;
    }

    static void save(SysConfigService configs, String key, String value) {
        SysConfig current = configs.getOne(new LambdaQueryWrapper<SysConfig>().eq(SysConfig::getConfigKey, key));
        if (current == null) {
            SysConfig created = new SysConfig();
            created.setConfigKey(key);
            created.setConfigName(switch (key) {
                case USER_THEME_KEY -> "允许用户切换主题";
                case USER_OPTIONS_KEY -> "用户可选主题";
                default -> "当前客户主题";
            });
            created.setConfigValue(value);
            created.setValueType("text");
            created.setConfigGroup("主题商店");
            created.setRemark("由主题商店保存；授权失效时业务接口自动回退默认主题");
            configs.save(created);
            configs.evictCache(key);
            return;
        }
        current.setConfigValue(value);
        configs.updateById(current);
        configs.evictCache(key);
    }

    /** 用户自选只支持系统明暗主题，选项和开关在同一事务保存，不改变租户当前主题。 */
    @Transactional(rollbackFor = Exception.class)
    public Snapshot preferences(Boolean enabled, List<String> choices) {
        if (choices != null) {
            if (choices.isEmpty() || choices.stream().anyMatch(id -> !DEFAULT_THEME.equals(id) && !DARK_THEME.equals(id)))
                throw new BusinessException(400, "用户只能在系统明暗主题中选择");
            save(configs, USER_OPTIONS_KEY, String.join(",", choices.stream().distinct().toList()));
        }
        save(configs, USER_THEME_KEY, enabled.toString());
        return read(platform, configs);
    }
}
