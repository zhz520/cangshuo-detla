package com.delta.admin.media;

import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.*;

class MediaMysqlLifecycleTest {
    @TempDir Path uploads;
    private static final String DIRECTORY = "2026/01/02/";

    @Test
    void isolatedMysqlInventoryCompressAndRemoveOnlyEligibleMedia() throws Exception {
        String port = System.getenv("DELTA_MEDIA_QA_PORT");
        String database = System.getenv("DELTA_MEDIA_QA_DB");
        assumeTrue(port != null && database != null, "Run via the disposable MySQL fixture");
        assertTrue(port.matches("[0-9]{1,5}") && database.matches("delta_p2a_[a-f0-9]{32}"));
        var ds = new DriverManagerDataSource("jdbc:mysql://127.0.0.1:" + port + "/" + database,
                "media_fixture", System.getenv("DELTA_MEDIA_QA_AUTH"));
        var jdbc = new JdbcTemplate(ds);
        var repo = new MediaAssetRepository(jdbc);
        var registry = mock(TenantRegistry.class);
        var paths = new MediaPaths(uploads.resolve("alpha").toString(), registry, "/file/", "");
        var scope = paths.current();
        var scanner = new MediaReferenceScanner(jdbc);
        var service = new MediaLibraryService(repo, paths, scanner, 500);
        var clock = Clock.fixed(Instant.now().plus(Duration.ofDays(2)), ZoneId.systemDefault());
        var deletion = new MediaDeletion(repo, paths, scanner, clock);
        var maintenance = new MediaMaintenance(paths, repo, service, deletion, scanner);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        tx.setIsolationLevel(TransactionTemplate.ISOLATION_READ_COMMITTED);
        String orphan = "/file/" + DIRECTORY + "1".repeat(32) + ".jpg";
        String used = "/file/" + DIRECTORY + "2".repeat(32) + ".jpg";
        String large = "/file/" + DIRECTORY + "3".repeat(32) + ".png";
        var stale = scope.resolve(orphan, true);
        var inUse = scope.resolve(used, true);
        var oversized = scope.resolve(large, true);
        var privateFile = uploads.resolve("alpha/private/identity").resolve(DIRECTORY + "4".repeat(32) + ".jpg");
        var otherTenant = uploads.resolve("beta").resolve(DIRECTORY + "5".repeat(32) + ".jpg");
        assertTrue(ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), "jpg", stale.toFile()));
        Files.copy(stale, inUse);
        for (var path : new Path[]{privateFile, otherTenant}) {
            Files.createDirectories(path.getParent());
            Files.copy(stale, path);
        }
        var noisy = new BufferedImage(900, 700, BufferedImage.TYPE_INT_RGB);
        var random = new Random(1047);
        for (int y = 0; y < noisy.getHeight(); y++)
            for (int x = 0; x < noisy.getWidth(); x++) noisy.setRGB(x, y, random.nextInt());
        assertTrue(ImageIO.write(noisy, "png", oversized.toFile()));
        assertTrue(Files.size(oversized) > 500 * 1024);
        try {
            maintenance.start("inventory");
            var status = MediaLibrarySafetyTest.awaitMaintenance(maintenance);
            assertEquals("DONE", status.status());
            assertEquals(3, status.indexed());
        } finally {
            maintenance.shutdown();
        }
        assertEquals(3, repo.summary(scope).totalCount());
        jdbc.update("INSERT INTO media_fixture_reference(html_body,json_urls) VALUES(?,JSON_ARRAY(?))",
                "<img src='/file/thumbnail/320/" + DIRECTORY + "2".repeat(32) + ".jpg'>", used);
        long orphanId = id(jdbc, orphan), usedId = id(jdbc, used), largeId = id(jdbc, large);
        var snapshot = scanner.snapshot(scope, java.util.List.of(orphan, used, large));
        assertTrue(snapshot.complete());
        assertEquals(2, snapshot.lookup(scope, repo.require(scope, usedId, false)).referenceCount());
        assertFalse(snapshot.lookup(scope, repo.require(scope, usedId, false)).deleteAllowed());
        assertTrue(snapshot.lookup(scope, repo.require(scope, orphanId, false)).deleteAllowed());
        assertEquals("GRACE_PERIOD", new MediaDeletion(repo, paths, scanner).delete(orphanId, false, true).reason());
        var safe = tx.execute(status -> deletion.deleteFromSnapshot(orphanId, false, true, snapshot));
        assertTrue(safe.deleted(), () -> "orphan state: " + safe);
        assertFalse(Files.exists(stale));
        var requiresConfirmation = tx.execute(status -> deletion.delete(usedId, false, false));
        assertTrue(requiresConfirmation.complete());
        assertEquals(2, requiresConfirmation.referenceCount());
        assertTrue(Files.exists(inUse));
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                Map.of("userId", 7L, "userType", "ADMIN"), null, "ROLE_ADMIN"));
        try {
            assertTrue(tx.execute(status -> deletion.delete(usedId, true, false)).deleted());
        } finally {
            SecurityContextHolder.clearContext();
            TenantContext.clear();
        }
        assertFalse(Files.exists(inUse));
        var compressed = tx.execute(status -> service.compress(largeId));
        assertTrue(compressed.changed());
        assertTrue(Files.size(oversized) <= 500 * 1024);
        assertNotNull(ImageIO.read(oversized.toFile()));
        assertEquals(large, compressed.asset().path());
        assertTrue(Files.exists(privateFile));
        assertTrue(Files.exists(otherTenant));
        assertEquals(1, repo.summary(scope).totalCount());
    }

    @Test
    void currentReferencesExcludeSoftDeletedProductsAndKeepLivePosters() throws Exception {
        String port = System.getenv("DELTA_MEDIA_QA_PORT");
        String database = System.getenv("DELTA_MEDIA_QA_DB");
        assumeTrue(port != null && database != null, "Run via the disposable MySQL fixture");
        assertTrue(port.matches("[0-9]{1,5}") && database.matches("delta_p2a_[a-f0-9]{32}"));
        var jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:mysql://127.0.0.1:" + port + "/" + database,
                "media_fixture", System.getenv("DELTA_MEDIA_QA_AUTH")));
        var paths = new MediaPaths(uploads.toString(), mock(TenantRegistry.class), "/file/", "");
        var scope = paths.current();
        var repo = new MediaAssetRepository(jdbc);
        var scanner = new MediaReferenceScanner(jdbc);
        String removed = "/file/" + DIRECTORY + "6".repeat(32) + ".jpg";
        String shared = "/file/" + DIRECTORY + "7".repeat(32) + ".jpg";
        String pinned = "/file/" + DIRECTORY + "8".repeat(32) + ".jpg";
        for (String path : java.util.List.of(removed, shared, pinned)) {
            var file = scope.resolve(path, true);
            assertTrue(ImageIO.write(new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB), "jpg", file.toFile()));
            repo.insert(scope, path, "fixture.jpg", Files.size(file), 20, 20, "image/jpeg", path.equals(pinned));
        }
        jdbc.update("INSERT INTO product (id, category_id, name, cover_image, detail, deleted) VALUES (13911,1,'removed',?,?,1), (13912,1,'shared',?,'',0)",
                removed, "<img src='" + shared + "'><img src='" + pinned + "'>", shared);
        var snapshot = scanner.snapshot(scope, java.util.List.of(removed, shared, pinned));
        assertTrue(snapshot.complete());
        assertFalse(snapshot.referenced(removed));
        assertTrue(snapshot.poster(shared));
        var delete = new MediaDeletion(repo, paths, scanner);
        var lifecycle = new MediaLifecycleEvents(paths, repo, scanner, delete, null);
        try {
            lifecycle.detached(new com.delta.common.file.service.PublicImageEvents.Detached(null,
                    java.util.List.of(removed, shared, pinned), java.util.List.of()));
            long until = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (Files.exists(scope.resolve(removed, false)) && System.nanoTime() < until) Thread.sleep(20);
            assertFalse(Files.exists(scope.resolve(removed, false)));
            assertNull(jdbc.queryForObject("SELECT MAX(id) FROM media_asset WHERE path=?", Long.class, removed));
            assertTrue(Files.exists(scope.resolve(shared, false)));
            assertTrue(Files.exists(scope.resolve(pinned, false)));
        } finally {
            lifecycle.shutdown();
            jdbc.update("DELETE FROM media_asset WHERE path IN (?,?,?)", removed, shared, pinned);
            jdbc.update("DELETE FROM product WHERE id IN (13911,13912)");
        }
    }

    private long id(JdbcTemplate jdbc, String path) {
        return jdbc.queryForObject("SELECT id FROM media_asset WHERE path=?", Long.class, path);
    }
}
