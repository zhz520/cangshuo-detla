package com.delta.admin.media;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

final class MediaRetentionAge {
    private static final Pattern DATE_PREFIX = Pattern.compile("^/file/(?:[A-Za-z0-9_-]+/)?([0-9]{4}/[0-9]{2}/[0-9]{2})/");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu/MM/dd").withResolverStyle(ResolverStyle.STRICT);

    private MediaRetentionAge() {}

    static String historicalBefore(LocalDate today) {
        return DATE.format(today.minusDays(2));
    }

    private static LocalDate historicalDate(String path, LocalDate today) {
        var matcher = DATE_PREFIX.matcher(path);
        if (!matcher.find()) return null;
        try {
            var date = LocalDate.parse(matcher.group(1), DATE);
            return date.isBefore(today.minusDays(2)) ? date : null;
        } catch (DateTimeParseException invalid) {
            return null;
        }
    }

    static boolean historical(String path, LocalDate today) {
        return historicalDate(path, today) != null;
    }

    static LocalDateTime indexedAt(String path, LocalDateTime diskTime, LocalDate today) {
        var date = historicalDate(path, today);
        return date == null ? diskTime : date.atTime(LocalTime.of(23, 59, 59));
    }

    static boolean indexProtected(String path, LocalDateTime created, LocalDateTime updated, LocalDateTime now) {
        // Imported rows used to initialize both fields from the copied file's timestamps.
        // A later media edit/encoding that advanced updatedAt keeps its own grace period.
        if (created.equals(updated) && historical(path, now.toLocalDate())) return false;
        var cutoff = now.minusHours(24);
        return created.isAfter(cutoff) || updated.isAfter(cutoff);
    }
}
