package com.delta.admin.media;

import com.delta.common.exception.BusinessException;
import com.delta.common.file.service.BoundedImageEncoding;
import com.delta.common.tenant.TenantContext;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.RejectedExecutionException;

@Service
@Slf4j
class MediaMaintenance {
    record Batch(List<Long> deleted, List<MediaDeletion.Deletion> blocked) {}
    record JobStatus(String id, String action, String status, long total, long scanned, long indexed,
                     long compressed, long deleted, long skipped, long freedBytes, int percent, String error) {}
    private static final int MAX_DELETE_BATCH = 2000;
    private final MediaPaths paths;
    private final MediaAssetRepository assets;
    private final MediaLibraryService media;
    private final MediaDeletion deletion;
    private final MediaReferenceScanner scanner;
    private final Map<Path, Job> active = new ConcurrentHashMap<>();
    private final Set<Path> inventoried = ConcurrentHashMap.newKeySet();
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(2, 2, 0L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32), job -> {
                var thread = new Thread(job, "media-library-task");
                thread.setDaemon(true);
                return thread;
            });

    private static class Job {
        final String id = UUID.randomUUID().toString();
        final String action;
        final Set<Long> selection;
        volatile boolean stop;
        boolean dailyPending; // guarded by active
        volatile JobStatus state;
        long total, scanned, indexed, compressed, deleted, skipped, freed;
        Job(String action, Set<Long> selection) {
            this.action = action;
            this.selection = selection;
            publish("QUEUED", null);
        }
        boolean finished() { return List.of("DONE", "STOPPED", "FAILED").contains(state.status()); }
        void publish(String status, String message) {
            int percent = "DONE".equals(status) ? 100 : total == 0 ? 0 : (int)Math.min(99, scanned * 100d / total);
            state = new JobStatus(id, action, status, total, scanned, indexed, compressed, deleted, skipped,
                    freed, percent, message);
        }
    }

    MediaMaintenance(MediaPaths paths, MediaAssetRepository assets, MediaLibraryService media, MediaDeletion deletion,
                     MediaReferenceScanner scanner) {
        this.paths = paths;
        this.assets = assets;
        this.media = media;
        this.deletion = deletion;
        this.scanner = scanner;
    }

    void firstOpen() {
        var scope = paths.current();
        if (inventoried.contains(scope.root())) return;
        try { start("inventory"); }
        catch (BusinessException failure) {
            if (failure.getCode() != 429 && failure.getCode() != 409) throw failure;
        }
    }

    JobStatus start(String action) { return start(action, null); }

    JobStatus start(String action, List<Long> ids) {
        if (!List.of("inventory", "compress", "cleanup").contains(action))
            throw new BusinessException(404, "未知媒体维护操作");
        if (ids != null && (!"compress".equals(action) || ids.isEmpty()
                || ids.stream().anyMatch(id -> id == null || id <= 0)))
            throw new BusinessException(400, "所选图片无效");
        return enqueue(paths.current(), action, ids == null ? Set.of() : Set.copyOf(ids));
    }

    JobStatus daily() { return enqueue(paths.current(), "daily", Set.of()); }

    // 同一媒体根目录只运行一项维护；重复请求返回原任务，冲突的每日任务留待本次结束后补跑。
    private JobStatus enqueue(MediaPaths.Scope scope, String action, Set<Long> selection) {
        synchronized (active) {
            var current = active.get(scope.root());
            if (current != null && !current.finished()) {
                if (current.action.equals(action) && current.selection.equals(selection)) return current.state;
                if ("daily".equals(action)) {
                    current.dailyPending = true;
                    return current.state;
                }
                throw new BusinessException(409, "本租户已有媒体维护任务");
            }
            var job = new Job(action, selection);
            active.put(scope.root(), job);
            try { executor.execute(() -> execute(scope, job)); }
            catch (RejectedExecutionException limit) {
                active.remove(scope.root(), job);
                throw new BusinessException(429, "媒体维护任务排队已满，请稍后再试");
            }
            return job.state;
        }
    }

    JobStatus status(String id, boolean stop) {
        var job = active.get(paths.current().root());
        if (job == null || (id != null && !job.id.equals(id))) {
            if (id == null) return null;
            throw new BusinessException(404, "媒体任务不存在");
        }
        if (stop && !job.finished()) job.stop = true;
        return job.state;
    }

    @PreDestroy
    void shutdown() { executor.shutdownNow(); }

    // 后台线程恢复入队时的租户并复核媒体范围；退出时清除上下文，避免复用线程串租户。
    private void execute(MediaPaths.Scope scope, Job job) {
        try {
            TenantContext.clear();
            try (var ignored = scope.tenant() == null ? null : TenantContext.open(scope.tenant())) {
                if (!scope.equals(paths.current())) throw new IllegalStateException("Media tenant scope changed");
                job.publish("RUNNING", null);
                if ("daily".equals(job.action)) {
                    inventoryFull(scope, job);
                    if (!job.stop) inventoried.add(scope.root());
                    if (!job.stop) processFull(scope, job, false);
                    if (!job.stop) processFull(scope, job, true);
                } else if ("inventory".equals(job.action)) {
                    inventoryFull(scope, job);
                    if (!job.stop) inventoried.add(scope.root());
                } else processFull(scope, job, "cleanup".equals(job.action));
                job.publish(job.stop ? "STOPPED" : "DONE", null);
                log.info("媒体维护结束 action={}, status={}, scanned={}, indexed={}, compressed={}, deleted={}, skipped={}",
                        job.action, job.state.status(), job.scanned, job.indexed, job.compressed, job.deleted, job.skipped);
            }
        } catch (InterruptedException canceled) {
            Thread.currentThread().interrupt();
            job.publish("STOPPED", null);
        } catch (Exception error) {
            log.warn("媒体维护失败 action={}, errorType={}", job.action, error.getClass().getSimpleName());
            job.publish("FAILED", error instanceof BusinessException ? error.getMessage() : "媒体维护失败，请重新核对");
        } finally {
            try {
                synchronized (active) {
                    if (job.dailyPending && active.get(scope.root()) == job && !executor.isShutdown())
                        enqueue(scope, "daily", Set.of());
                }
            } catch (BusinessException unavailable) {
                log.warn("每日媒体维护未入队: code={}", unavailable.getCode());
            } finally {
                TenantContext.clear();
            }
        }
    }

    private void inventoryFull(MediaPaths.Scope scope, Job job) throws IOException, InterruptedException {
        if (Files.notExists(scope.root(), LinkOption.NOFOLLOW_LINKS)) return;
        if (!Files.isDirectory(scope.root(), LinkOption.NOFOLLOW_LINKS) || !scope.root().equals(scope.root().toRealPath()))
            throw new IOException("Invalid media root");
        var indexed = assets.indexedPaths(scope);
        var candidates = new ArrayList<Path>();
        collectFull(scope, scope.root(), indexed, candidates, () -> job.stop);
        job.total += candidates.size();
        job.publish("RUNNING", null);
        var batch = new ArrayList<MediaAssetRepository.Historical>(100);
        for (var file : candidates) {
            if (job.stop) break;
            for (;;) {
                if (job.stop) break;
                try (var identity = scope.capture(file)) {
                    String canonical = scope.diskPath(file);
                    String format = MediaLibraryService.format(canonical);
                    var info = BoundedImageEncoding.header(identity.readPath());
                    var attrs = identity.attributes();
                    if (!format.equals(info.format()) || !identity.unchanged()) job.skipped++;
                    else {
                        var diskTime = LocalDateTime.ofInstant(attrs.creationTime().compareTo(attrs.lastModifiedTime()) > 0
                                ? attrs.creationTime().toInstant() : attrs.lastModifiedTime().toInstant(), ZoneId.systemDefault());
                        batch.add(new MediaAssetRepository.Historical(canonical, file.getFileName().toString(),
                                attrs.size(), info.width(), info.height(), MediaLibraryService.mime(format),
                                MediaRetentionAge.indexedAt(canonical, diskTime, java.time.LocalDate.now())));
                    }
                    break;
                } catch (IOException ignored) { job.skipped++; break; }
                catch (BusinessException busy) {
                    if (busy.getCode() != 429) throw busy;
                    Thread.sleep(125);
                }
            }
            if (job.stop) break;
            job.scanned++;
            if (batch.size() == 100) flush(job, batch);
            job.publish("RUNNING", null);
        }
        flush(job,batch);
    }

    private void flush(Job job, ArrayList<MediaAssetRepository.Historical> batch) {
        if (batch.isEmpty()) return;
        assets.importHistoricalBatch(batch);
        job.indexed += batch.size();
        batch.clear();
    }

    private void collectFull(MediaPaths.Scope scope, Path dir, Set<String> indexed,
                             List<Path> files, BooleanSupplier stop) throws IOException {
        if (stop.getAsBoolean() || !scope.datedDirectory(dir) || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)
                || !dir.equals(dir.toRealPath())) return;
        try (var stream = Files.newDirectoryStream(dir)) {
            for (Path file : stream) {
                if (stop.getAsBoolean()) break;
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) collectFull(scope,file,indexed,files,stop);
                else if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    String url=scope.diskPath(file);
                    if (url != null && !indexed.contains(url)) files.add(file);
                }
            }
        }
    }

    private void processFull(MediaPaths.Scope scope, Job job, boolean cleanup) throws InterruptedException {
        var rows = assets.maintenanceCandidates(scope,cleanup,media.targetBytes());
        if (!job.selection.isEmpty()) rows = rows.stream().filter(row -> job.selection.contains(row.id())).toList();
        job.total += rows.size();
        job.publish("RUNNING", null);
        if (job.stop || rows.isEmpty()) return;
        var snapshot = scanner.snapshot(scope, rows.stream().map(MediaAssetRepository.Candidate::path).toList(),
                () -> job.stop);
        if (job.stop) return;
        if (!snapshot.complete()) throw new BusinessException(503, "引用扫描未完成，未更改图片");
        for (var row : rows) {
            if (job.stop) break;
            if (cleanup && snapshot.referenced(row.path())) {
                job.skipped++;
                job.scanned++;
                job.publish("RUNNING", null);
                continue;
            }
            while (!job.stop) {
                try {
                    if (cleanup) {
                        var result = deletion.deleteFromSnapshot(row.id(), false, true, snapshot);
                        if (result.deleted()) { job.deleted++; job.freed += result.freedBytes(); }
                        else job.skipped++;
                    } else {
                        long limit = snapshot.poster(row.path()) ? BoundedImageEncoding.POSTER_LIMIT : media.targetBytes();
                        if (row.size() <= limit) { job.skipped++; break; }
                        var result = media.compressAtLimit(row.id(), limit);
                        if (result.changed()) { job.compressed++; job.freed += result.freedBytes(); }
                        else job.skipped++;
                    }
                    break;
                } catch (BusinessException failure) {
                    if (failure.getCode() != 429 || cleanup) { job.skipped++; break; }
                    // Normal uploads and maintenance share the same global encoding permits.
                    Thread.sleep(150);
                }
            }
            if (job.stop) break;
            job.scanned++;
            job.publish("RUNNING", null);
        }
    }

    Batch deleteBatch(List<Long> ids, boolean force) {
        if (ids == null || ids.isEmpty() || ids.size() > MAX_DELETE_BATCH || ids.stream().anyMatch(id -> id == null || id <= 0))
            throw new BusinessException(400, "请选择 1 至 " + MAX_DELETE_BATCH + " 张图片");
        var scope = paths.current();
        var unique = new LinkedHashSet<>(ids);
        var candidates = assets.findBatch(scope, unique);
        var deleted = new ArrayList<Long>();
        var blocked = new ArrayList<MediaDeletion.Deletion>();
        var snapshot = scanner.snapshot(scope, candidates.values().stream().map(MediaAsset::path).toList());
        for (long id : unique) {
            if (!candidates.containsKey(id)) {
                blocked.add(MediaDeletion.blocked(id, "NOT_FOUND"));
                continue;
            }
            if (!snapshot.complete()) {
                blocked.add(MediaDeletion.blocked(id, "SCAN_INCOMPLETE"));
                continue;
            }
            try {
                var result = deletion.deleteFromSnapshot(id, force, false, snapshot);
                if (result.deleted()) deleted.add(id);
                else blocked.add(result);
            } catch (BusinessException failure) {
                blocked.add(MediaDeletion.blocked(id, failure.getCode() == 404 ? "NOT_FOUND" : "UNAVAILABLE"));
            }
        }
        return new Batch(deleted, blocked);
    }
}
