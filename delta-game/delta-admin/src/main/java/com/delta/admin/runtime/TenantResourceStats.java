package com.delta.admin.runtime;

import com.delta.common.exception.BusinessException;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantRegistry;
import com.delta.platform.PlatformService;
import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class TenantResourceStats {
    private static final long TTL = TimeUnit.SECONDS.toNanos(60);
    private static final long RETRY_DELAY = TimeUnit.SECONDS.toNanos(10);
    private static final String PRIVATE = "wxpay";
    private static final Set<String> IMAGE_TYPES = Set.of("png", "jpg", "jpeg", "gif", "webp", "avif", "bmp", "svg", "ico", "heic");
    private static final String DATABASE_TOTALS = """
            SELECT COUNT(*) AS table_count, COALESCE(SUM(COALESCE(DATA_LENGTH,0) + COALESCE(INDEX_LENGTH,0)),0) AS byte_count
            FROM information_schema.TABLES
            WHERE TABLE_SCHEMA = DATABASE() AND TABLE_TYPE = 'BASE TABLE'
            """;

    public record Summary(long enabledModuleCount, long databaseTableCount, long databaseBytes,
                          long attachmentCount, long attachmentBytes, long imageCount, long imageBytes) {}
    private record Database(long count, long bytes) {}
    record FilesTotal(long attachments, long bytes, long images, long imageBytes) {}
    private record Cached(Summary summary, long deadline) {}

    private final JdbcTemplate jdbc;
    private final TenantRegistry tenants;
    private final PlatformService platform;
    private final Path uploadBase;
    private final LongSupplier clock;
    private final ConcurrentHashMap<String, Cached> cached = new ConcurrentHashMap<>();

    @Autowired
    public TenantResourceStats(JdbcTemplate jdbc, TenantRegistry tenants, PlatformService platform,
                               @Value("${file.upload.path:/data/upload}") String uploadBase) {
        this(jdbc, tenants, platform, Path.of(uploadBase), System::nanoTime);
    }

    TenantResourceStats(JdbcTemplate jdbc, TenantRegistry tenants, PlatformService platform,
                        Path uploadBase, LongSupplier clock) {
        this.jdbc = jdbc;
        this.tenants = tenants;
        this.platform = platform;
        this.uploadBase = uploadBase.toAbsolutePath().normalize();
        this.clock = clock;
    }

    // 仅汇总当前实例的库表和上传目录；共享模式按有效租户独立采样和缓存。
    public Summary current() {
        boolean shared = tenants.isSharedEnabled();
        String tenant = shared ? TenantContext.requireId() : "@standalone";
        if (shared && tenants.findById(tenant).filter(row -> row.active()).isEmpty()) {
            throw new BusinessException(503, "当前租户不可用");
        }
        Cached result = cached.compute(tenant, (key, previous) -> {
            if (previous != null && clock.getAsLong() - previous.deadline() < 0) return previous;
            try {
                Summary summary = collect(shared ? key : null);
                return new Cached(summary, clock.getAsLong() + TTL);
            } catch (IOException | DirectoryIteratorException | org.springframework.dao.DataAccessException ex) {
                // Never expose absolute paths, DB names, or another tenant's last successful sample.
                return new Cached(null, clock.getAsLong() + RETRY_DELAY);
            }
        });
        if (result.summary() == null) throw new BusinessException(503, "本租户资源统计暂不可用，请稍后重试");
        return result.summary();
    }

    private Summary collect(String tenant) throws IOException {
        // JdbcTemplate resolves the selected database via the current tenant's routing data source.
        Database database = jdbc.queryForObject(DATABASE_TOTALS, (row, index) ->
                new Database(row.getLong("table_count"), row.getLong("byte_count")));
        if (database == null) throw new IOException("missing database aggregate");
        long modules = platform.features().stream().filter(f -> f.entitled() && f.enabled()).count();
        FilesTotal files = countUploads(uploadBase, tenant);
        return new Summary(modules, database.count(), database.bytes(), files.attachments(), files.bytes(),
                files.images(), files.imageBytes());
    }

    static FilesTotal countUploads(Path base, String tenant) throws IOException {
        base = base.toAbsolutePath().normalize();
        if (tenant != null) {
            com.delta.common.tenant.TenantIds.requireValid(tenant);
            if (excluded(tenant)) throw new IOException("invalid upload scope");
        }
        var counters = new Counter();
        if (Files.notExists(base, LinkOption.NOFOLLOW_LINKS)) return counters.total();
        if (!base.equals(base.toRealPath()) || !Files.isDirectory(base, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("invalid upload root");
        }
        try (DirectoryStream<Path> opened = Files.newDirectoryStream(base)) {
            if (opened instanceof SecureDirectoryStream<Path> secure) {
                if (tenant == null) counters.scan(secure, 0);
                else {
                    SecureDirectoryStream<Path> scoped;
                    try {
                        scoped = secure.newDirectoryStream(Path.of(tenant), LinkOption.NOFOLLOW_LINKS);
                    } catch (NoSuchFileException absent) {
                        return counters.total();
                    }
                    try (scoped) { counters.scan(scoped, 0); }
                }
            } else {
                // Development filesystems may not provide a handle-relative API. Fail shut in
                // shared mode rather than risk following a concurrently swapped tenant directory.
                if (tenant != null) throw new IOException("secure tenant directory traversal unavailable");
                counters.scanStandalone(base, 0);
            }
        }
        return counters.total();
    }

    private static boolean excluded(String name) {
        return name.startsWith(".") || name.equalsIgnoreCase("private") || name.equalsIgnoreCase(PRIVATE);
    }

    private static final class Counter {
        private static final long MAX_ENTRIES = 250_000;
        private final long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        private long count, bytes, images, imageBytes, entries;

        void guard(int depth) throws IOException {
            if (depth > 20 || ++entries > MAX_ENTRIES || System.nanoTime() - end >= 0) {
                throw new IOException("attachment inventory budget exceeded");
            }
        }

        void scan(SecureDirectoryStream<Path> scope, int depth) throws IOException {
            for (Path item : scope) {
                guard(depth);
                Path name = item.getFileName();
                if (excluded(name.toString())) continue;
                try {
                    var view = scope.getFileAttributeView(name, BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
                    var attr = view.readAttributes();
                    if (attr.isDirectory()) {
                        try (var child = scope.newDirectoryStream(name, LinkOption.NOFOLLOW_LINKS)) {
                            scan(child, depth + 1);
                        }
                    } else if (attr.isRegularFile()) add(name, attr.size());
                } catch (NoSuchFileException removed) {
                    // File disappeared during this read-only sample.
                }
            }
        }

        void scanStandalone(Path root, int depth) throws IOException {
            if (!root.equals(root.toRealPath())) throw new IOException("redirected upload path");
            try (var items = Files.newDirectoryStream(root)) {
                for (Path item : items) {
                    guard(depth);
                    if (excluded(item.getFileName().toString())) continue;
                    try {
                        var attr = Files.readAttributes(item, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                        if (attr.isDirectory()) scanStandalone(item, depth + 1);
                        else if (attr.isRegularFile()) add(item.getFileName(), attr.size());
                    } catch (NoSuchFileException removed) {
                        // Concurrent disappearance is harmless.
                    }
                }
            }
        }

        private void add(Path name, long size) {
            count++;
            bytes += size;
            String file = name.toString();
            int dot = file.lastIndexOf('.');
            if (dot >= 0 && IMAGE_TYPES.contains(file.substring(dot + 1).toLowerCase(Locale.ROOT))) {
                images++;
                imageBytes += size;
            }
        }

        FilesTotal total() { return new FilesTotal(count, bytes, images, imageBytes); }
    }
}
