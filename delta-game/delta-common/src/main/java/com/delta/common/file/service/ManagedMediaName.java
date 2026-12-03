package com.delta.common.file.service;

import java.util.UUID;
import java.util.regex.Pattern;

/** Disjoint from the compact and standard UUID names used by existing uploads. */
public final class ManagedMediaName {
    public static final String PATTERN = "a39de17a-[a-f0-9]{24}\\.(?:jpg|png|gif)";
    private static final Pattern NAME = Pattern.compile(PATTERN);

    private ManagedMediaName() {}

    public static String create(String extension) {
        String name = "a39de17a-" + UUID.randomUUID().toString().replace("-", "").substring(0, 24)
                + "." + extension;
        if (!matches(name)) throw new IllegalArgumentException("Unsupported media extension");
        return name;
    }

    public static boolean matches(String name) { return NAME.matcher(name).matches(); }
}
