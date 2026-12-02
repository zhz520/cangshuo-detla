package com.delta.system.service.config;

import com.delta.common.exception.BusinessException;
import java.util.Set;

/** Public config is an identifier, never a URL, CSS declaration or arbitrary font family. */
public final class SiteFont {
    public static final String KEY = "site_font_family";
    public static final String DEFAULT = "system";
    private static final Set<String> VALUES = Set.of(DEFAULT, "lxgw-wenkai", "smiley-sans",
            "source-han-sans", "source-han-sans-heavy", "source-han-serif", "resource-han-rounded");

    private SiteFont() {}

    public static String read(String value) {
        return value != null && VALUES.contains(value) ? value : DEFAULT;
    }

    static String validate(String value) {
        if (value == null || !VALUES.contains(value)) throw new BusinessException(400, "请选择内置的全站字体");
        return value;
    }
}
