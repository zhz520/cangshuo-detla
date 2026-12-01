package com.delta.common.customer;

import java.util.regex.Pattern;

/** Prevent stored buyer phone numbers embedded in fulfillment text from leaking into player responses. */
public final class BuyerPrivacy {
    private static final Pattern MOBILE = Pattern.compile(
            "(?<![0-9])(?:\\+?86[ -]?)?1[3-9][0-9][ -]?[0-9]{4}[ -]?[0-9]{4}(?![0-9])");

    private BuyerPrivacy() {}

    public static String maskPhone(String text) {
        return text == null ? null : MOBILE.matcher(text).replaceAll("****");
    }
}
