package com.delta.common.file;

import com.delta.common.tenant.TenantContext;
import java.util.regex.Pattern;

/** Public upload references are names, not arbitrary URLs. Do not decode or normalize attacker input. */
public final class OwnedImagePath {
    private OwnedImagePath() {}
    private static final Pattern DATED = Pattern.compile("/file/(?:(?<tenant>[a-z0-9][a-z0-9-]{0,47})/)?[0-9]{4}/[0-9]{2}/[0-9]{2}/[A-Za-z0-9_-]{1,96}\\.(?i:png|jpe?g|gif|webp)");
    public static boolean valid(String path) {
        if (path == null) return false;
        var m = DATED.matcher(path);
        return m.matches() && java.util.Objects.equals(m.group("tenant"), TenantContext.currentIdOrNull());
    }
}
