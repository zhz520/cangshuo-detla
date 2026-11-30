package com.delta.platform;

import org.springframework.context.annotation.Import;
import com.delta.common.annotation.OpLog;
import com.delta.common.domain.R;
import com.delta.common.exception.BusinessException;
import com.delta.system.service.SysConfigService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Locale;

/** Customer-facing theme store; theme ownership is a paid platform entitlement. */
@RestController
@Import(ThemePreferenceSettings.class)
@RequestMapping("/admin/platform/themes")
@PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('system.manage')")
@RequiredArgsConstructor
public class ThemeController {
    private final ThemePreferenceSettings commands;

    public static final String DARK_THEME = ThemePreferenceSettings.DARK_THEME;
    public static final String USER_OPTIONS_KEY = ThemePreferenceSettings.USER_OPTIONS_KEY;
    public static final String USER_OPTIONS_DEFAULT = ThemePreferenceSettings.USER_OPTIONS_DEFAULT;
    public static final String USER_THEME_KEY = ThemePreferenceSettings.USER_THEME_KEY;
    public static final String DEFAULT_THEME = ThemePreferenceSettings.DEFAULT_THEME;
    public static final String NEUMORPHISM_THEME = ThemePreferenceSettings.NEUMORPHISM_THEME;
    public static final String ACTIVE_THEME_KEY = ThemePreferenceSettings.ACTIVE_THEME_KEY;
    public static final String THEME_FEATURE = ThemePreferenceSettings.THEME_FEATURE;
    private static final List<String> SUPPORTED = ThemePreferenceSettings.SUPPORTED;

    private final PlatformService platform;
    private final SysConfigService configs;

    public record ThemeOption(String id, String name, String description, boolean active,
                              boolean entitled, boolean enabled, String reason) {}
    public record ThemeState(String activeTheme, List<ThemeOption> themes, boolean userSwitchEnabled, List<String> userThemeOptions) {}
    public record ActivateRequest(@NotBlank @Size(max = 32) String themeId) {}

    public record PreferenceRequest(@jakarta.validation.constraints.NotNull Boolean enabled, @Size(min = 1, max = 2) List<String> choices) {}

    @PutMapping("/preferences")
    @OpLog(module = "platform", operation = "设置用户主题切换权限")
    public R<ThemeState> preferences(@Valid @RequestBody PreferenceRequest request) {
        return R.ok(view(commands.preferences(request.enabled(), request.choices())));
    }

    @GetMapping
    public R<ThemeState> list() {
        return R.ok(state());
    }

    @PutMapping("/active")
    @OpLog(module = "platform", operation = "切换客户主题")
    public R<ThemeState> activate(@Valid @RequestBody ActivateRequest body, HttpServletRequest request) {
        String themeId = body.themeId().trim().toLowerCase(Locale.ROOT);
        if (!SUPPORTED.contains(themeId)) throw new BusinessException(400, "主题不存在或暂不支持");
        if (NEUMORPHISM_THEME.equals(themeId)) platform.requireFeature(THEME_FEATURE, request.getServerName());
        ThemePreferenceSettings.save(configs, ACTIVE_THEME_KEY, themeId);
        return R.ok(state());
    }

    private ThemeState state() {
        return view(ThemePreferenceSettings.read(platform, configs));
    }

    private ThemeState view(ThemePreferenceSettings.Snapshot snapshot) {
        String active = snapshot.active();
        var theme = snapshot.theme();
        ThemeOption classic = new ThemeOption(DEFAULT_THEME, "经典清爽", "保留当前浅色、清晰的业务界面。",
                DEFAULT_THEME.equals(active), true, true, "默认主题始终可用");
        ThemeOption neumorphism = new ThemeOption(NEUMORPHISM_THEME, "柔光拟态", "柔和表面、轻阴影与清晰主操作区的网页端主题。",
                NEUMORPHISM_THEME.equals(active), theme != null && theme.entitled(),
                theme != null && theme.enabled(), theme == null ? "当前版本未包含主题模块" : theme.reason());
        ThemeOption dark = new ThemeOption(DARK_THEME, "暗黑", "系统主题，无需购买。",
                DARK_THEME.equals(active), true, true, "系统自带");
        return new ThemeState(active, List.of(classic, neumorphism, dark),
                snapshot.userSwitchEnabled(), snapshot.userOptions());
    }

    static List<String> userOptions(SysConfigService configs) {
        return ThemePreferenceSettings.userOptions(configs);
    }

}
