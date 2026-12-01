package com.delta.common.customer;

import java.util.regex.Pattern;
import com.delta.common.tenant.TenantContext;

/** Prevent stored buyer phone numbers embedded in fulfillment text from leaking into player responses. */
public final class BuyerPrivacy {
    private static final Pattern MOBILE = Pattern.compile(
            "(?<![0-9])(?:\\+?86[ -]?)?1[3-9][0-9][ -]?[0-9]{4}[ -]?[0-9]{4}(?![0-9])");
    private static final Pattern UPLOAD_IMAGE = Pattern.compile(
            "/file/(?:(?<tenant>[a-z0-9][a-z0-9-]{0,47})/)?[0-9]{4}/[0-9]{2}/[0-9]{2}/"
                    + "[a-fA-F0-9-]{32,36}\\.(?i:jpe?g|png|gif|webp)");

    private BuyerPrivacy() {}

    public static String maskPhone(String text) {
        return text == null ? null : MOBILE.matcher(text).replaceAll("****");
    }

    /** User-controlled avatar values must not expose a private path, external URL or embedded identifier. */
    public static String publicAvatar(String value) {
        if (value == null) return null;
        var upload = UPLOAD_IMAGE.matcher(value);
        if (!upload.matches() || MOBILE.matcher(value).find()
                || upload.group("tenant") != null && !upload.group("tenant").equals(TenantContext.currentIdOrNull()))
            return null;
        return value;
    }
}
