package com.delta.admin.media;

import com.delta.common.tenant.TenantRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MediaRetentionAgeTest {
    @TempDir Path root;

    @Test
    void copiedHistoricalOrphanMayBeDeletedButRecentEditedPinnedAndReferencedFilesAreProtected() throws Exception {
        var zone = ZoneId.systemDefault();
        var now = LocalDateTime.of(2026, 12, 4, 12, 0);
        var instant = now.atZone(zone).toInstant();
        var paths = new MediaPaths(root.toString(), mock(TenantRegistry.class), "/file/", "");
        var scope = paths.current();
        var assets = mock(MediaAssetRepository.class);
        var scanner = mock(MediaReferenceScanner.class);
        var deletion = new MediaDeletion(assets, paths, scanner, Clock.fixed(instant, zone));
        for (int id = 1; id <= 5; id++) {
            String date = id == 2 ? "2026/12/02" : "2026/12/01";
            String path = "/file/" + date + "/" + "%032x".formatted(id) + ".jpg";
            var created = id == 3 ? now.minusDays(3) : now;
            var row = MediaAsset.fromRow(id, path, "fixture.jpg", 3, 1, 1, "image/jpeg", id == 4, created, now);
            var disk = scope.resolve(path, true);
            Files.write(disk, new byte[]{1, 2, 3});
            Files.setLastModifiedTime(disk, FileTime.from(instant));
            when(assets.require(scope, id, true)).thenReturn(row);
            when(scanner.scan(scope, row)).thenReturn(id != 5
                    ? new MediaReferenceScanner.Result("UNREFERENCED", List.of(), true, "NO_REFERENCES", 0, true)
                    : new MediaReferenceScanner.Result("REFERENCED", List.of(), true, "REFERENCES_FOUND", 1, false));
            var result = deletion.delete(id, false, true);
            assertEquals(List.of("DELETED", "GRACE_PERIOD", "GRACE_PERIOD", "PINNED", "REFERENCES_FOUND").get(id-1), result.reason());
            assertEquals(id != 1, Files.exists(disk));
        }
    }

    @Test
    void indexDateUsesOnlyValidOldTenantPathsAndKeepsRecentTimestamps() {
        var now = LocalDateTime.of(2026, 12, 4, 12, 0);
        assertEquals(LocalDateTime.of(2026, 12, 1, 23, 59, 59),
                MediaRetentionAge.indexedAt("/file/jax/2026/12/01/test.png", now, now.toLocalDate()));
        assertEquals(now, MediaRetentionAge.indexedAt("/file/2026/12/02/test.png", now, now.toLocalDate()));
        assertEquals(now, MediaRetentionAge.indexedAt("/file/2026/02/30/test.png", now, now.toLocalDate()));
    }
}
