package com.delta.notification.service;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Shared scalar conversions for notification template variables. */
final class NotificationTemplateValues {
    private NotificationTemplateValues() {}
    static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    static void put(Map<String, String> values, String key, Object value) {
        if (isPresent(value)) values.put(key, String.valueOf(value).trim());
    }

    static boolean isPresent(Object value) {
        return value != null && !String.valueOf(value).isBlank() && !"null".equalsIgnoreCase(String.valueOf(value));
    }

    static boolean hasValue(Object value) {
        return isPresent(value) && !"-".equals(String.valueOf(value).trim());
    }

    static String text(Object value, String fallback) {
        return isPresent(value) ? String.valueOf(value).trim() : fallback;
    }

    static String upper(Object value) {
        return Objects.toString(value, "").trim().toUpperCase(Locale.ROOT);
    }

    static Long number(Object value) {
        if (value instanceof Number number) return number.longValue();
        try { return isPresent(value) ? Long.valueOf(String.valueOf(value)) : null; }
        catch (NumberFormatException ignored) { return null; }
    }

    static String time(Object value) {
        if (!isPresent(value)) return "-";
        if (value instanceof LocalDateTime time) return time.format(TIME);
        if (value instanceof Timestamp stamp) return stamp.toLocalDateTime().format(TIME);
        if (value instanceof Date date) return new Timestamp(date.getTime()).toLocalDateTime().format(TIME);
        return String.valueOf(value).replace('T', ' ');
    }
}
