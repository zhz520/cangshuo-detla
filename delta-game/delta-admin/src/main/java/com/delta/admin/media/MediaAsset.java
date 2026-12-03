package com.delta.admin.media;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

public record MediaAsset(long id, String path, String name, long sizeBytes, int width, int height,
                         String mime, boolean pinned, LocalDateTime createdAt, LocalDateTime updatedAt,
                         String previewUrl, String source, boolean compressAllowed, String retention) {
    static MediaAsset fromRow(long id, String path, String name, long size, int width, int height,
                              String mime, boolean pinned, LocalDateTime created, LocalDateTime updated) {
        String fileName = path.substring(path.lastIndexOf('/') + 1);
        boolean managed = com.delta.common.file.service.ManagedMediaName.matches(fileName);
        var cutoff = LocalDateTime.now().minus(24, ChronoUnit.HOURS);
        String retention = pinned ? "PINNED" : created.isAfter(cutoff) || updated.isAfter(cutoff)
                ? "GRACE_PERIOD" : "CANDIDATE";
        return new MediaAsset(id, path, name, size, width, height, mime, pinned, created, updated,
                path + "?v=" + updated.toEpochSecond(ZoneOffset.UTC) + "-" + size,
                managed ? "MANAGED" : "HISTORICAL", !"image/gif".equals(mime), retention);
    }
}
