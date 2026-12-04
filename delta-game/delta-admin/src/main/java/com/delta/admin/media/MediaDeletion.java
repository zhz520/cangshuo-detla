package com.delta.admin.media;

import com.delta.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import com.delta.common.security.utils.SecurityUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

@Service
@Slf4j
public class MediaDeletion {
    public record Deletion(long id, String status, String reason, long referenceCount,
                           List<MediaReferenceScanner.Reference> references, boolean complete, long freedBytes) {
        boolean deleted() { return "DELETED".equals(status); }
    }

    private final MediaAssetRepository assets;
    private final MediaPaths paths;
    private final MediaReferenceScanner scanner;
    private final Clock clock;

    @Autowired
    MediaDeletion(MediaAssetRepository assets, MediaPaths paths, MediaReferenceScanner scanner) {
        this(assets, paths, scanner, Clock.systemDefaultZone());
    }

    MediaDeletion(MediaAssetRepository assets, MediaPaths paths, MediaReferenceScanner scanner, Clock clock) {
        this.assets = assets;
        this.paths = paths;
        this.scanner = scanner;
        this.clock = clock;
    }

    // A fresh per-image transaction rechecks ownership, pin, grace period and file identity.
    // Full jobs reuse only their tenant-scoped reference snapshot.
    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 30)
    public Deletion delete(long id, boolean force, boolean cleanup) {
        return apply(id, force, cleanup, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 30)
    public Deletion deleteFromSnapshot(long id, boolean force, boolean cleanup, MediaReferenceScanner.Snapshot snapshot) {
        return apply(id, force, cleanup, snapshot);
    }

    // 持有租户素材行锁时核对保留标记、引用和文件身份；人工强制删除也不能跳过不完整的扫描。
    private Deletion apply(long id, boolean force, boolean cleanup, MediaReferenceScanner.Snapshot snapshot) {
        var scope = paths.current();
        var asset = assets.require(scope, id, true);
        Long operator = force && !cleanup ? SecurityUtils.getUserId() : null;
        if (asset.pinned()) return blocked(id, "PINNED");
        var cutoff = Instant.now(clock).minus(Duration.ofHours(24));
        var now = LocalDateTime.now(clock);
        if (cleanup && MediaRetentionAge.indexProtected(asset.path(), asset.createdAt(), asset.updatedAt(), now))
            return blocked(id, "GRACE_PERIOD");
        try (var file = scope.capture(scope.resolve(asset.path(), false))) {
            var attrs = file.attributes();
            if (cleanup && !MediaRetentionAge.historical(asset.path(), now.toLocalDate())
                    && (attrs.creationTime().toInstant().isAfter(cutoff)
                    || attrs.lastModifiedTime().toInstant().isAfter(cutoff))) return blocked(id, "GRACE_PERIOD");
            var result = snapshot == null ? scanner.scan(scope, asset) : snapshot.lookup(scope, asset);
            if (!result.complete() || (result.referenceCount() > 0 && (!force || cleanup)))
                return new Deletion(id, result.status(), result.reason(), result.referenceCount(),
                        result.references(), result.complete(), 0);
            if (!file.unchanged()) return blocked(id, "FILE_CHANGED");
            assets.delete(asset);
            Files.delete(file.original());
            MediaLibraryService.invalidate(scope, asset, attrs);
            if (result.referenceCount() > 0)
                log.info("管理员已确认删除被引用的媒体: operatorId={}, assetId={}, referenceCount={}",
                        operator, id, result.referenceCount());
            return new Deletion(id, "DELETED", "DELETED", result.referenceCount(), result.references(), true, attrs.size());
        } catch (IOException error) {
            throw new BusinessException(409, "无法安全删除此图片");
        }
    }

    static Deletion blocked(long id, String reason) {
        return new Deletion(id, "UNKNOWN", reason, 0, List.of(), false, 0);
    }
}
