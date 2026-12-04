package com.delta.admin.media;

import com.delta.common.file.service.BoundedImageEncoding;
import com.delta.common.file.service.PublicImageEvents;
import com.delta.common.tenant.TenantContext;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Component
@Slf4j
class MediaLifecycleEvents {
    private static final Pattern PATH = Pattern.compile(
            "(?:(?i:https?:)?//[^/\\s\"'<>]+)?/file/(?:thumbnail/[0-9]+/)?(?:[A-Za-z0-9_-]+/)?[0-9]{4}/[0-9]{2}/[0-9]{2}/[a-fA-F0-9-]{32,36}\\.(?i:jpe?g|png|gif)(?![A-Za-z0-9_./-])");
    private final MediaPaths paths;
    private final com.delta.system.service.config.InstanceWebUrls.Source domains;
    private final MediaAssetRepository assets;
    private final MediaReferenceScanner scanner;
    private final MediaDeletion deletion;
    private final ThreadPoolExecutor recycle = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(64), job -> {
                var thread = new Thread(job, "media-detach-recovery");
                thread.setDaemon(true);
                return thread;
            });

    MediaLifecycleEvents(MediaPaths paths, MediaAssetRepository assets, MediaReferenceScanner scanner, MediaDeletion deletion,
                         com.delta.system.service.config.InstanceWebUrls.Source domains) {
        this.paths = paths;
        this.domains = domains;
        this.assets = assets;
        this.scanner = scanner;
        this.deletion = deletion;
    }

    @EventListener
    void uploaded(PublicImageEvents.Uploaded event) {
        try {
            var scope = paths.current();
            if (!Objects.equals(event.tenantId(), scope.tenant()) || !scope.owns(event.path())) return;
            var info = event.info();
            assets.importHistoricalBatch(List.of(new MediaAssetRepository.Historical(event.path(),
                    MediaLibraryService.safeName(event.name()), event.bytes(), info.width(), info.height(),
                    MediaLibraryService.mime(info.format()), LocalDateTime.now())));
        } catch (RuntimeException failure) {
            log.warn("媒体上传登记失败，保留原图等待盘点: {}", failure.getClass().getSimpleName());
        }
    }

    // fallbackExecution is for existing single-statement autocommit commands: publishers call only after success.
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void detached(PublicImageEvents.Detached event) {
        try {
            var scope = paths.current();
            if (!Objects.equals(event.tenantId(), scope.tenant())) return;
            var parsingScope = scope;
            if (scope.tenant() == null && domains != null) {
                var hosts = new HashSet<>(scope.hosts());
                domains.currentWebUrls().domains().forEach(host -> {
                    if (host != null && !host.isBlank()) hosts.add(host.toLowerCase(java.util.Locale.ROOT));
                });
                parsingScope = new MediaPaths.Scope(scope.root(), null, Set.copyOf(hosts));
            }
            var removed = canonical(parsingScope, event.before());
            removed.removeAll(canonical(parsingScope, event.after()));
            if (!removed.isEmpty()) recycle.execute(() -> reclaim(scope, removed));
        } catch (RuntimeException failure) {
            log.warn("即时媒体回收未入队，由定时任务兜底: {}", failure.getClass().getSimpleName());
        }
    }

    // 仅重查已解除引用的本租户文件；引用扫描不完整时整批停止回收。
    private void reclaim(MediaPaths.Scope requested, Set<String> removed) {
        TenantContext.clear();
        try (var ignored = requested.tenant() == null ? null : TenantContext.open(requested.tenant())) {
            var scope = paths.current();
            if (!requested.equals(scope)) return;
            // Work in batches for large product delete requests; scan only detached paths.
            var all = List.copyOf(removed);
            for (int offset = 0; offset < all.size(); offset += 1000) {
                var batch = Set.copyOf(all.subList(offset, Math.min(all.size(), offset + 1000)));
                var rows = assets.findPaths(scope, batch);
                var missing = new HashSet<>(batch);
                rows.forEach(row -> missing.remove(row.path()));
                if (indexMissing(scope, missing)) rows = assets.findPaths(scope, batch);
                var snapshot = scanner.snapshot(scope, rows.stream().map(MediaAsset::path).toList());
                if (!snapshot.complete()) {
                    log.warn("即时回收引用扫描未完成，未删除文件");
                    return;
                }
                for (var row : rows) {
                    if (row.pinned() || snapshot.referenced(row.path())) continue;
                    try { deletion.deleteFromSnapshot(row.id(), false, false, snapshot); }
                    catch (RuntimeException failure) {
                        log.warn("即时媒体回收未完成: assetId={}, errorType={}",
                                row.id(), failure.getClass().getSimpleName());
                    }
                }
            }
        } catch (RuntimeException failure) {
            log.warn("即时媒体回收未完成: {}", failure.getClass().getSimpleName());
        } finally {
            TenantContext.clear();
        }
    }

    private boolean indexMissing(MediaPaths.Scope scope, Set<String> missing) {
        var imported = new java.util.ArrayList<MediaAssetRepository.Historical>();
        for (String path : missing) {
            try (var file = scope.capture(scope.resolve(path, false))) {
                var info = BoundedImageEncoding.header(file.readPath());
                if (!info.format().equals(MediaLibraryService.format(path)) || !file.unchanged()) continue;
                imported.add(new MediaAssetRepository.Historical(path, file.original().getFileName().toString(),
                        file.attributes().size(), info.width(), info.height(), MediaLibraryService.mime(info.format()),
                        MediaRetentionAge.indexedAt(path,
                                LocalDateTime.ofInstant(file.attributes().lastModifiedTime().toInstant(), ZoneId.systemDefault()),
                                java.time.LocalDate.now())));
            } catch (IOException ignored) {
                // Missing or unsafe legacy files are never removed through this path.
            }
        }
        if (imported.isEmpty()) return false;
        assets.importHistoricalBatch(imported);
        return true;
    }

    static Set<String> canonical(MediaPaths.Scope scope, List<String> values) {
        var result = new HashSet<String>();
        for (String value : values) {
            value = value.replace("\\/", "/");
            var matcher = PATH.matcher(value);
            while (matcher.find()) {
                String raw = matcher.group();
                if (!raw.startsWith("/file/")) {
                    if (!scope.acceptsHost(raw.startsWith("//") ? "https:" + raw : raw)) continue;
                    raw = raw.substring(raw.indexOf("/file/"));
                } else if (matcher.start() > 0 && "/:".indexOf(value.charAt(matcher.start() - 1)) >= 0) {
                    continue;
                }
                raw = raw.replaceFirst("^/file/thumbnail/[0-9]+/", "/file/");
                String path = scope.legacyCanonical(raw);
                if (path != null) result.add(path);
            }
        }
        return result;
    }

    @PreDestroy
    void shutdown() { recycle.shutdownNow(); }
}
