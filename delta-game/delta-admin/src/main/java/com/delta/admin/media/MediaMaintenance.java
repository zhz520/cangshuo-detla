package com.delta.admin.media;

import com.delta.common.exception.BusinessException;
import com.delta.common.file.service.BoundedImageEncoding;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

@Service
@Slf4j
class MediaMaintenance {
    record Report(int indexed, int compressed, int deleted, int skipped, boolean more) {}
    record Batch(List<Long> deleted, List<MediaDeletion.Deletion> blocked) {}
    private static final int INVENTORY_BATCH = 120;
    private static final int CHANGE_BATCH = 20;
    private final MediaPaths paths;
    private final MediaAssetRepository assets;
    private final MediaLibraryService media;
    private final MediaDeletion deletion;
    private final ConcurrentHashMap<Path, Progress> progress = new ConcurrentHashMap<>();

    private static final class Progress {
        String inventory = "";
        long compress;
        long cleanup;
        boolean opened;
    }

    MediaMaintenance(MediaPaths paths, MediaAssetRepository assets, MediaLibraryService media, MediaDeletion deletion) {
        this.paths = paths;
        this.assets = assets;
        this.media = media;
        this.deletion = deletion;
    }

    void firstOpen() {
        var scope = paths.current();
        var cursor = progress.computeIfAbsent(scope.root(), ignored -> new Progress());
        synchronized (cursor) {
            if (cursor.opened) return;
            try {
                inventory(scope, cursor);
                cursor.opened = true;
            } catch (IOException | RuntimeException error) {
                log.warn("首次媒体盘点未完成: errorType={}", error.getClass().getSimpleName());
            }
        }
    }

    Report run(String action) {
        var scope = paths.current();
        var cursor = progress.computeIfAbsent(scope.root(), ignored -> new Progress());
        synchronized (cursor) {
            try {
                return switch (action) {
                    case "inventory" -> inventory(scope, cursor);
                    case "compress" -> maintain(scope, cursor, false);
                    case "cleanup" -> maintain(scope, cursor, true);
                    default -> throw new BusinessException(404, "未知媒体维护操作");
                };
            } catch (IOException error) {
                throw new BusinessException(503, "无法读取本租户公开图片目录");
            }
        }
    }

    Batch deleteBatch(List<Long> ids, boolean force) {
        if (ids == null || ids.isEmpty() || ids.size() > CHANGE_BATCH || ids.stream().anyMatch(id -> id == null || id <= 0))
            throw new BusinessException(400, "请选择 1 至 20 张图片");
        var deleted = new ArrayList<Long>();
        var blocked = new ArrayList<MediaDeletion.Deletion>();
        for (var id : new LinkedHashSet<>(ids)) {
            try {
                var result = deletion.delete(id, force, false);
                if (result.deleted()) deleted.add(id);
                else blocked.add(result);
            } catch (BusinessException failure) {
                blocked.add(MediaDeletion.blocked(id, failure.getCode() == 404 ? "NOT_FOUND" : "UNAVAILABLE"));
            }
        }
        return new Batch(deleted, blocked);
    }

    private Report inventory(MediaPaths.Scope scope, Progress cursor) throws IOException {
        if (Files.notExists(scope.root(), LinkOption.NOFOLLOW_LINKS)) return new Report(0, 0, 0, 0, false);
        var before = cursor.inventory;
        var batch = new ArrayList<Path>();
        collect(scope, scope.root(), before, batch);
        int indexed = 0, skipped = 0;
        int n = Math.min(batch.size(), INVENTORY_BATCH);
        for (int i = 0; i < n; i++) {
            var file = batch.get(i);
            String canonical = scope.diskPath(file);
            try {
                if (!assets.alreadyIndexed(canonical)) {
                    try (var identity = scope.capture(file)) {
                        var attrs = identity.attributes();
                        String format = MediaLibraryService.format(canonical);
                        var info = BoundedImageEncoding.header(identity.readPath());
                        if (!format.equals(info.format()) || !identity.unchanged()) {
                            skipped++;
                        } else {
                            var time = attrs.creationTime().compareTo(attrs.lastModifiedTime()) > 0
                                    ? attrs.creationTime() : attrs.lastModifiedTime();
                            assets.importHistorical(canonical, file.getFileName().toString(), attrs.size(),
                                    info.width(), info.height(), MediaLibraryService.mime(format),
                                    LocalDateTime.ofInstant(time.toInstant(), ZoneId.systemDefault()));
                            indexed++;
                        }
                    }
                }
            } catch (BusinessException busy) {
                if (busy.getCode() == 429) return new Report(indexed, 0, 0, skipped, true);
                throw busy;
            } catch (IOException noImage) {
                skipped++;
            }
            cursor.inventory = canonical;
        }
        boolean more = batch.size() > INVENTORY_BATCH;
        if (!more) cursor.inventory = "";
        return new Report(indexed, 0, 0, skipped, more);
    }

    private void collect(MediaPaths.Scope scope, Path directory, String after, List<Path> batch) throws IOException {
        if (!scope.datedDirectory(directory) || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                || !directory.equals(directory.toRealPath())) return;
        if (!directory.equals(scope.root())) {
            String prefix = scope.prefix() + scope.root().relativize(directory).toString().replace('\\', '/') + "/";
            if (!after.startsWith(prefix) && prefix.compareTo(after) < 0) return;
        }
        try (var stream = Files.list(directory)) {
            for (Path path : stream.sorted(Comparator.comparing(p -> p.getFileName().toString())).toList()) {
                if (batch.size() > INVENTORY_BATCH) break;
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) collect(scope, path, after, batch);
                else if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    String canonical = scope.diskPath(path);
                    if (canonical != null && canonical.compareTo(after) > 0) batch.add(path);
                }
            }
        }
    }

    private Report maintain(MediaPaths.Scope scope, Progress cursor, boolean cleanup) {
        var ids = assets.maintenanceIds(scope, cleanup, media.targetBytes(), cleanup ? cursor.cleanup : cursor.compress,
                CHANGE_BATCH + 1);
        int changed = 0, skipped = 0, completed = 0;
        long deadline = System.nanoTime() + Duration.ofSeconds(12).toNanos();
        for (var id : ids) {
            if (completed >= CHANGE_BATCH || System.nanoTime() >= deadline) break;
            try {
                boolean didChange = cleanup ? deletion.delete(id, false, true).deleted() : media.compress(id).changed();
                if (didChange) changed++;
                else skipped++;
            } catch (BusinessException failure) {
                if (failure.getCode() == 429) break;
                skipped++;
            }
            if (cleanup) cursor.cleanup = id;
            else cursor.compress = id;
            completed++;
        }
        boolean more = completed < ids.size();
        if (!more) {
            if (cleanup) cursor.cleanup = 0;
            else cursor.compress = 0;
        }
        return new Report(0, cleanup ? 0 : changed, cleanup ? changed : 0, skipped, more);
    }
}
