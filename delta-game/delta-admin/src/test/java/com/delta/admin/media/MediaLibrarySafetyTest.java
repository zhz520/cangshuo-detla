package com.delta.admin.media;

import com.delta.common.exception.BusinessException;
import com.delta.common.security.service.StaffPermissions;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantProperties;
import com.delta.common.tenant.TenantRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MediaLibrarySafetyTest {
    @TempDir Path root;
    private static final String LEGACY = "2026/01/02/0123456789abcdef0123456789abcdef.jpg";

    @AfterEach
    void clearContext() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void onlyOwnDatedPublicPathsAreAccepted() {
        var scope = new MediaPaths.Scope(root.resolve("alpha"), "alpha", Set.of("alpha.test"));
        assertFalse(scope.owns("/file/alpha/../" + LEGACY));
        assertFalse(scope.owns("/file/alpha/%2e%2e/" + LEGACY));
        assertFalse(scope.owns("/file/beta/" + LEGACY));
        assertFalse(scope.managed("/file/alpha/" + LEGACY));
        assertTrue(scope.managed(scope.newPath("jpg", LocalDate.now())));
    }

    @Test
    void detachedUrlsAreRestrictedToTheCurrentTenantNamespaceAndHost() {
        var scope = new MediaPaths.Scope(root.resolve("alpha"), "alpha", Set.of("alpha.test"));
        String owned = "/file/alpha/" + LEGACY;
        assertEquals(Set.of(owned), MediaLifecycleEvents.canonical(scope, List.of(
                "<img src='https://alpha.test" + owned + "?v=1'>", "/file/thumbnail/320/" + LEGACY)));
        assertEquals(Set.of(), MediaLifecycleEvents.canonical(scope, List.of(
                "https://other.test" + owned, "/file/beta/" + LEGACY, "//another.test" + owned,
                "/file/alpha/private/" + LEGACY)));
    }

    @Test
    void rejectsSymlinkDirectoryWithoutTouchingTarget() throws IOException {
        var scope = new MediaPaths.Scope(root.resolve("alpha"), "alpha", Set.of());
        Path other = Files.createDirectory(root.resolve("other"));
        try { Files.createSymbolicLink(scope.root(), other); }
        catch (IOException | UnsupportedOperationException error) {
            org.junit.jupiter.api.Assumptions.assumeTrue(false, "Filesystem does not support test symlinks");
        }
        assertThrows(IOException.class, () -> scope.resolve("/file/alpha/" + LEGACY, true));
        try (var entries = Files.list(other)) { assertEquals(0, entries.count()); }
    }

    @Test
    void deletionFailsClosedThenRequiresExplicitConfirmationForKnownReferences() throws IOException {
        var assets = mock(MediaAssetRepository.class);
        var scanner = mock(MediaReferenceScanner.class);
        var paths = independentPaths();
        var scope = paths.current();
        String publicPath = scope.newPath("png", LocalDate.now());
        var old = LocalDateTime.now().minusDays(2);
        var asset = MediaAsset.fromRow(42, publicPath, "fixture.png", 4, 1, 1, "image/png", false, old, old);
        Path target = scope.resolve(publicPath, true);
        Files.write(target, new byte[]{1, 2, 3, 4});
        when(assets.require(scope, 42, true)).thenReturn(asset);
        var deletion = new MediaDeletion(assets, paths, scanner);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                Map.of("userId", 7L, "userType", "ADMIN"), null, "ROLE_ADMIN"));
        var location = new MediaReferenceScanner.Reference("product", "images");
        when(scanner.scan(scope, asset))
                .thenReturn(new MediaReferenceScanner.Result("UNKNOWN", List.of(), false, "SCAN_INCOMPLETE", 0, false))
                .thenReturn(new MediaReferenceScanner.Result("REFERENCED", List.of(location), false, "REFERENCES_FOUND", 1, true));
        assertFalse(deletion.delete(42, true, false).complete());
        assertEquals(List.of(location), deletion.delete(42, false, false).references());
        assertArrayEquals(new byte[]{1, 2, 3, 4}, Files.readAllBytes(target));
        assertTrue(deletion.delete(42, true, false).deleted());
        assertFalse(Files.exists(target));
        verify(assets).delete(asset);
    }

    @Test
    void uploadedPngIsPublishedWithOriginalTypeAndBadExtensionNeverRegisters() throws IOException {
        var assets = mock(MediaAssetRepository.class);
        var paths = independentPaths();
        var service = new MediaLibraryService(assets, paths, mock(MediaReferenceScanner.class), 500);
        when(assets.insert(eq(paths.current()), anyString(), anyString(), anyLong(), anyInt(), anyInt(), anyString(), anyBoolean()))
                .thenAnswer(call -> {
                    var now = LocalDateTime.now();
                    return MediaAsset.fromRow(7, call.getArgument(1), call.getArgument(2), call.getArgument(3),
                            call.getArgument(4), call.getArgument(5), call.getArgument(6), call.getArgument(7), now, now);
                });
        var source = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(new BufferedImage(4, 3, BufferedImage.TYPE_INT_ARGB), "png", source));
        var forged = new org.springframework.mock.web.MockMultipartFile("file", "wrong.jpg", "image/jpeg", source.toByteArray());
        assertEquals(400, assertThrows(BusinessException.class, () -> service.upload(forged, true)).getCode());
        verifyNoInteractions(assets);
        MultipartFile upload = new org.springframework.mock.web.MockMultipartFile("file", "original.png", "image/png", source.toByteArray());
        var saved = service.upload(upload, true);
        assertTrue(saved.pinned());
        assertEquals("PINNED", saved.retention());
        assertEquals("MANAGED", saved.source());
        assertEquals("image/png", saved.mime());
        assertTrue(saved.previewUrl().startsWith(saved.path() + "?v="));
        Path stored = paths.current().resolve(saved.path(), false);
        assertEquals(4, ImageIO.read(stored.toFile()).getWidth());
        try (var entries = Files.list(stored.getParent())) {
            assertEquals(List.of(stored), entries.toList());
        }
    }

    @Test
    void replacementKeepsUrlAndFormatAndRejectsHistoricalOrMismatchedContent() throws IOException {
        var assets = mock(MediaAssetRepository.class);
        var paths = independentPaths();
        var scope = paths.current();
        var scanner = mock(MediaReferenceScanner.class);
        var service = new MediaLibraryService(assets, paths, scanner, 500);
        var now = LocalDateTime.now();
        String publicPath = scope.newPath("png", LocalDate.now());
        var original = MediaAsset.fromRow(7, publicPath, "original.png", 90, 2, 2, "image/png", false, now, now);
        var historical = MediaAsset.fromRow(8, "/file/" + LEGACY, "old.jpg", 99, 2, 2, "image/jpeg", false, now, now);
        var target = scope.resolve(publicPath, true);
        Files.write(target, png(2, 2));
        byte[] before = Files.readAllBytes(target);
        when(scanner.scan(scope, original)).thenReturn(new MediaReferenceScanner.Result(
                "UNREFERENCED", List.of(), true, "NO_REFERENCES", 0, true));
        when(assets.require(scope, 7, true)).thenReturn(original);
        when(assets.require(scope, 8, true)).thenReturn(historical);
        var renamed = new org.springframework.mock.web.MockMultipartFile("file", "replacement.jpg", "image/jpeg", png(3, 4));
        var replacement = new org.springframework.mock.web.MockMultipartFile("file", "replacement.png", "image/png", png(3, 4));
        assertEquals(400, assertThrows(BusinessException.class, () -> service.replace(7, renamed)).getCode());
        assertEquals(409, assertThrows(BusinessException.class, () -> service.replace(8, replacement)).getCode());
        assertArrayEquals(before, Files.readAllBytes(target));
        when(assets.require(scope, 7, false)).thenAnswer(ignored -> {
            var pixels = ImageIO.read(target.toFile());
            return MediaAsset.fromRow(7, publicPath, original.name(), Files.size(target), pixels.getWidth(),
                    pixels.getHeight(), "image/png", false, now, now.plusSeconds(1));
        });
        var replaced = service.replace(7, replacement);
        assertEquals(original.path(), replaced.path());
        assertEquals(original.name(), replaced.name());
        assertEquals("image/png", replaced.mime());
        assertEquals(3, replaced.width());
        assertEquals(4, replaced.height());
        assertNotEquals(original.previewUrl(), replaced.previewUrl());
        verify(assets).updateContent(original, Files.size(target), 3, 4);
        try (var entries = Files.list(target.getParent())) {
            assertEquals(List.of(target), entries.toList());
        }
    }

    @Test
    void fileIdentityDetectsDifferentObjectEvenWithSameSizeAndTimestamp() throws IOException {
        var scope = independentPaths().current();
        var original = scope.resolve("/file/" + LEGACY, true);
        Files.write(original, new byte[]{1, 2, 3});
        try (var identity = scope.capture(original)) {
            assertTrue(identity.unchanged());
            var replacement = original.resolveSibling("replacement.tmp");
            Files.write(replacement, new byte[]{4, 5, 6});
            Files.setLastModifiedTime(replacement, identity.attributes().lastModifiedTime());
            Files.move(replacement, original, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            assertFalse(identity.unchanged());
        }
        try (var entries = Files.list(original.getParent())) {
            assertEquals(List.of(original), entries.toList());
        }
    }

    @Test
    void tenantJobImportsBothReferencedAndUnreferencedPublicFilesButNeverPrivateDirectories() throws Exception {
        var tenants = new TenantRegistry(new TenantProperties());
        var paths = new MediaPaths(root.toString(), tenants, "/file/", "");
        var scope = paths.current();
        var assets = mock(MediaAssetRepository.class);
        var scanner = mock(MediaReferenceScanner.class);
        String path = "/file/" + LEGACY;
        var diskPath = scope.resolve(path, true);
        assertTrue(ImageIO.write(new BufferedImage(2, 3, BufferedImage.TYPE_INT_RGB), "jpg", diskPath.toFile()));
        Path unknown = diskPath.resolveSibling("11111111111111111111111111111111.jpg");
        Files.copy(diskPath, unknown);
        Path privatePath = root.resolve("private/identity").resolve(LEGACY);
        Files.createDirectories(privatePath.getParent());
        Files.copy(diskPath, privatePath);
        // Cross the old 120-item cutoff in a single async task.
        for (int i = 0; i < 130; i++) Files.copy(diskPath, diskPath.resolveSibling("%032x.jpg".formatted(100 + i)));
        when(assets.indexedPaths(scope)).thenReturn(java.util.Set.of(path));
        var service = new MediaLibraryService(assets, paths, scanner, 500);
        var maintenance = new MediaMaintenance(paths, assets, service, mock(MediaDeletion.class), scanner);
        try {
            new MediaLibraryJob(tenants, maintenance).inventory();
            var status = awaitMaintenance(maintenance);
            assertEquals("DONE", status.status());
            assertEquals(131, status.indexed());
            assertEquals(131, status.scanned());
            assertEquals(100, status.percent());
            verify(assets).indexedPaths(scope);
            verify(assets, times(2)).importHistoricalBatch(anyList());
        } finally {
            maintenance.shutdown();
        }
        assertTrue(Files.isRegularFile(unknown));
        assertTrue(Files.isRegularFile(privatePath));
    }

    @Test
    void demoMutationsRejectBeforeAssetsAreAccessed() {
        var service = mock(MediaLibraryService.class);
        var permissions = mock(StaffPermissions.class);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                Map.of("userId", 7L, "userType", "ADMIN"), null, "ROLE_ADMIN"));
        when(permissions.forStaff(7L, "ADMIN")).thenReturn(List.of("*", "demo.read"));
        var maintenance = mock(MediaMaintenance.class);
        var deletion = mock(MediaDeletion.class);
        var controller = new MediaLibraryController(service, permissions, maintenance, deletion, new MaintenanceJson(new com.fasterxml.jackson.databind.ObjectMapper()));
        assertEquals(403, assertThrows(BusinessException.class, () -> controller.upload(null, true)).getCode());
        assertEquals(403, assertThrows(BusinessException.class, () -> controller.compress(1)).getCode());
        assertEquals(403, assertThrows(BusinessException.class, () -> controller.replace(1, null)).getCode());
        assertEquals(403, assertThrows(BusinessException.class,
                () -> controller.rename(1, new MediaLibraryController.NameRequest("new"))).getCode());
        assertEquals(403, assertThrows(BusinessException.class,
                () -> controller.pin(1, new MediaLibraryController.PinRequest(true))).getCode());
        assertEquals(403, assertThrows(BusinessException.class, () -> controller.delete(1, true)).getCode());
        assertEquals(403, assertThrows(BusinessException.class, () -> controller.maintain("cleanup", null, null)).getCode());
        assertEquals(403, assertThrows(BusinessException.class, controller::maintenanceStatus).getCode());
        assertEquals(403, assertThrows(BusinessException.class, () -> controller.stopMaintenance("id")).getCode());
        verifyNoInteractions(maintenance, deletion);
        verifyNoInteractions(service);
        when(service.list(1, 20, null, null, "created_desc", null, null, true))
                .thenReturn(new MediaLibraryService.Page(List.of(), 0, 1, 20, true, false,
                        new MediaLibraryService.Summary(0, 0)));
        assertTrue(controller.list(1, 20, null, null, "created_desc", null, null).getData().readOnly());
    }

    static MediaMaintenance.JobStatus awaitMaintenance(MediaMaintenance maintenance) throws InterruptedException {
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(20).toNanos();
        do {
            var status = maintenance.status(null, false);
            if (status != null && java.util.Set.of("DONE", "FAILED", "STOPPED").contains(status.status())) return status;
            Thread.sleep(15);
        } while (System.nanoTime() < deadline);
        return fail("Async media task did not finish");
    }

    private MediaPaths independentPaths() {
        return new MediaPaths(root.toString(), new TenantRegistry(new TenantProperties()), "/file/", "");
    }

    private static byte[] png(int width, int height) throws IOException {
        var buffer = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB), "png", buffer));
        return buffer.toByteArray();
    }
}
