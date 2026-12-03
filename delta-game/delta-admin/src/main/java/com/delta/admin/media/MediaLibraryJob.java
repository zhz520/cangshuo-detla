package com.delta.admin.media;

import com.delta.common.file.service.BoundedImageEncoding;
import com.delta.common.tenant.BackgroundJobOutcome;
import com.delta.common.tenant.TenantRegistry;
import com.delta.common.tenant.TenantScheduler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;

/** Inspects retention and indexes verified legacy references; it never deletes originals. */
@Component
@Slf4j
class MediaLibraryJob {
    private final TenantRegistry tenants;
    private final MediaPaths paths;
    private final MediaAssetRepository assets;
    private final MediaReferenceScanner scanner;
    private final ApplicationEventPublisher outcomes;
    // Cursors are an optimization, never evidence of completion. Every source wraps
    // and scans again, so a new reference on a previously seen row is eventually read.
    private final Map<MediaPaths.Scope, Map<String, Long>> cursors = new HashMap<>();

    MediaLibraryJob(TenantRegistry tenants, MediaPaths paths, MediaAssetRepository assets,
                    MediaReferenceScanner scanner, ApplicationEventPublisher outcomes) {
        this.tenants = tenants;
        this.paths = paths;
        this.assets = assets;
        this.scanner = scanner;
        this.outcomes = outcomes;
    }

    @Scheduled(fixedDelayString = "${file.media.inventory-delay-ms:300000}",
            initialDelayString = "${file.media.inventory-initial-delay-ms:15000}")
    public void inventory() {
        TenantScheduler.runLocal("media-library-inventory", tenants, this::inspectTenant);
    }

    private void inspectTenant() {
        MediaPaths.Scope scope = paths.current();
        Map<String, Long> progress = cursors.computeIfAbsent(scope, ignored -> new HashMap<>());
        long deadline = System.nanoTime() + Duration.ofSeconds(12).toNanos();
        int indexed = 0;
        boolean incomplete = false;
        int start = Math.toIntExact(progress.getOrDefault("$start", 0L));
        for (int offset = 0; offset < MediaReferenceScanner.PUBLIC.size(); offset++) {
            if (Thread.currentThread().isInterrupted()) return;
            int position = (start + offset) % MediaReferenceScanner.PUBLIC.size();
            if (System.nanoTime() >= deadline) { incomplete = true; break; }
            var source = MediaReferenceScanner.PUBLIC.get(position);
            progress.put("$start", (long) ((position + 1) % MediaReferenceScanner.PUBLIC.size()));
            try {
                long cursor = progress.getOrDefault(source.table(), 0L);
                var batch = scanner.publicBatch(source, cursor, scope);
                incomplete |= batch.partial();
                boolean batchComplete = true;
                for (String canonical : batch.paths()) {
                    if (System.nanoTime() >= deadline || Thread.currentThread().isInterrupted()) {
                        incomplete = true;
                        batchComplete = false;
                        break;
                    }
                    if (importHistorical(scope, canonical)) indexed++;
                }
                if (batchComplete) progress.put(source.table(), batch.nextId());
            } catch (RuntimeException error) {
                incomplete = true;
                log.warn("历史媒体索引来源未完成: table={}, errorType={}", source.table(), error.getClass().getSimpleName());
            }
        }
        long candidates = assets.oldUnpinned(scope);
        BackgroundJobOutcome.record(outcomes, "media-library-inventory", incomplete ? "tenant_failed" : "succeeded");
        if (indexed > 0 || candidates > 0 || incomplete)
            log.info("媒体库巡检: indexed={}, ageCandidates={}, incomplete={}, originalsDeleted=0", indexed, candidates, incomplete);
    }

    private boolean importHistorical(MediaPaths.Scope scope, String canonical) {
        if (!scope.owns(canonical) || scope.managed(canonical) || assets.alreadyIndexed(canonical)) return false;
        try {
            var file = scope.resolve(canonical, false);
            try (var identity = scope.capture(file)) {
                var info = BoundedImageEncoding.inspect(identity.readPath());
                if (!info.format().equals(MediaLibraryService.format(canonical)) || !identity.unchanged()) return false;
                var before = identity.attributes();
                var timestamp = LocalDateTime.ofInstant(before.lastModifiedTime().toInstant(), ZoneId.systemDefault());
                assets.importHistorical(canonical, file.getFileName().toString(), before.size(), info.width(),
                        info.height(), MediaLibraryService.mime(info.format()), timestamp);
                return true;
            }
        } catch (IOException error) {
            // Broken, corrupt, missing, or unverifiable files are not surfaced. In
            // particular, inspection must not follow a symlink to another tenant.
            return false;
        }
    }
}
