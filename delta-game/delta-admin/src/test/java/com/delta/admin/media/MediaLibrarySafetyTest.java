package com.delta.admin.media;

import com.delta.common.exception.BusinessException;
import com.delta.common.security.service.StaffPermissions;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantProperties;
import com.delta.common.tenant.TenantRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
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
import java.util.LinkedHashSet;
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
    void historicalReferencesOnlyImportAllowedTenantNamespaceAndHosts() {
        var scope = new MediaPaths.Scope(root.resolve("alpha"), "alpha", Set.of("alpha.test"));
        var scanner = new MediaReferenceScanner(mock(JdbcTemplate.class), new ObjectMapper());
        var observed = new LinkedHashSet<String>();
        scanner.collect("""
                   <img src="https://alpha.test/file/thumbnail/320/%s?v=2">
                   <img src="/file/beta/%s">
                   <img src="https://beta.test/file/2026/01/02/11111111111111111111111111111111.jpg">
                   <img src="https://alpha.test@beta.test/file/2026/01/02/22222222222222222222222222222222.jpg">
                   <img src="/file/.private/%s">
                """.formatted(LEGACY, LEGACY, LEGACY), scope, observed, 0);
        scanner.collect("""
                {"nested":{"url":"\\/file\\/alpha\\/2026\\/01\\/02\\/33333333333333333333333333333333.png"}}
                """, scope, observed, 0);
        assertEquals(Set.of("/file/alpha/" + LEGACY,
                "/file/alpha/2026/01/02/33333333333333333333333333333333.png"), observed);
        assertFalse(scope.owns("/file/alpha/../" + LEGACY));
        assertFalse(scope.owns("/file/alpha/%2e%2e/" + LEGACY));
        assertFalse(scope.owns("/file/beta/" + LEGACY));
        assertFalse(scope.managed("/file/alpha/" + LEGACY));
        assertTrue(scope.managed(scope.newPath("jpg", LocalDate.now())));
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
    void noDeletionEvenForAnOldUnpinnedAssetAndNoScanIsUsedAsAuthorization() throws IOException {
        var assets = mock(MediaAssetRepository.class);
        var scanner = mock(MediaReferenceScanner.class);
        var paths = independentPaths();
        var scope = paths.current();
        String publicPath = scope.newPath("png", LocalDate.now());
        var old = LocalDateTime.now().minusDays(2);
        var asset = MediaAsset.fromRow(42, publicPath, "fixture.png", 4, 1, 1, "image/png", false, old, old);
        Path target = scope.resolve(publicPath, true);
        Files.write(target, new byte[]{1, 2, 3, 4});
        when(assets.require(scope, 42, false)).thenReturn(asset);
        var service = new MediaLibraryService(assets, paths, scanner, 500);
        assertEquals("CANDIDATE", asset.retention());
        assertEquals(409, assertThrows(BusinessException.class, () -> service.rejectDeletion(42)).getCode());
        assertArrayEquals(new byte[]{1, 2, 3, 4}, Files.readAllBytes(target));
        verifyNoInteractions(scanner);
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
        var service = new MediaLibraryService(assets, paths, mock(MediaReferenceScanner.class), 500);
        var now = LocalDateTime.now();
        String publicPath = scope.newPath("png", LocalDate.now());
        var original = MediaAsset.fromRow(7, publicPath, "original.png", 90, 2, 2, "image/png", false, now, now);
        var historical = MediaAsset.fromRow(8, "/file/" + LEGACY, "old.jpg", 99, 2, 2, "image/jpeg", false, now, now);
        var target = scope.resolve(publicPath, true);
        Files.write(target, png(2, 2));
        byte[] before = Files.readAllBytes(target);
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
    void tenantJobActuallyImportsReferencedHistoricalFileAndNotAnUnknownSibling() throws Exception {
        var tenants = new TenantRegistry(new TenantProperties());
        var paths = new MediaPaths(root.toString(), tenants, "/file/", "");
        var scope = paths.current();
        var assets = mock(MediaAssetRepository.class);
        var scanner = mock(MediaReferenceScanner.class);
        var events = mock(org.springframework.context.ApplicationEventPublisher.class);
        String path = "/file/" + LEGACY;
        var diskPath = scope.resolve(path, true);
        assertTrue(ImageIO.write(new BufferedImage(2, 3, BufferedImage.TYPE_INT_RGB), "jpg", diskPath.toFile()));
        Path unknown = diskPath.resolveSibling("11111111111111111111111111111111.jpg");
        Files.copy(diskPath, unknown);
        when(scanner.publicBatch(any(), eq(0L), eq(scope))).thenAnswer(call -> {
            MediaReferenceScanner.PublicSource source = call.getArgument(0);
            return new MediaReferenceScanner.PublicBatch(0, source.table().equals("user") ? Set.of(path) : Set.of(), false);
        });
        new MediaLibraryJob(tenants, paths, assets, scanner, events).inventory();
        verify(assets).importHistorical(eq(path), eq(diskPath.getFileName().toString()), eq(Files.size(diskPath)),
                eq(2), eq(3), eq("image/jpeg"), any());
        verify(assets, never()).alreadyIndexed(contains("11111111"));
        assertTrue(Files.isRegularFile(unknown));
    }

    @Test
    void advisoryScanReportsPositiveHtmlButNeverTreatsMissingTablesOrOtherTenantAsSafe() {
        var datasource = new org.springframework.jdbc.datasource.DriverManagerDataSource(
                "jdbc:h2:mem:media-scan;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(datasource);
        jdbc.execute("CREATE TABLE banner(image_url VARCHAR(500))");
        jdbc.execute("CREATE TABLE notice(content VARCHAR(500))");
        jdbc.update("INSERT INTO banner VALUES (?)", "https://beta.test/file/" + LEGACY);
        jdbc.update("INSERT INTO notice VALUES (?)", "<img src='/file/thumbnail/320/" + LEGACY + "'>");
        var scope = new MediaPaths.Scope(root.resolve("alpha"), "alpha", Set.of("alpha.test"));
        var now = LocalDateTime.now();
        var asset = MediaAsset.fromRow(8, "/file/alpha/" + LEGACY, "old.jpg", 99, 2, 2, "image/jpeg", false, now, now);
        var result = new MediaReferenceScanner(jdbc, new ObjectMapper()).scan(scope, asset);
        assertEquals("REFERENCED", result.status());
        assertEquals(List.of(new MediaReferenceScanner.Reference("notice", "content")), result.references());
        assertEquals("SCAN_INCOMPLETE", result.reason());
        assertFalse(result.deleteAllowed());
    }

    @Test
    void demoMutationsRejectBeforeAssetsAreAccessed() {
        var service = mock(MediaLibraryService.class);
        var permissions = mock(StaffPermissions.class);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                Map.of("userId", 7L, "userType", "ADMIN"), null, "ROLE_ADMIN"));
        when(permissions.forStaff(7L, "ADMIN")).thenReturn(List.of("*", "demo.read"));
        var controller = new MediaLibraryController(service, permissions);
        assertEquals(403, assertThrows(BusinessException.class, () -> controller.upload(null, true)).getCode());
        assertEquals(403, assertThrows(BusinessException.class, () -> controller.compress(1)).getCode());
        assertEquals(403, assertThrows(BusinessException.class, () -> controller.replace(1, null)).getCode());
        assertEquals(403, assertThrows(BusinessException.class,
                () -> controller.rename(1, new MediaLibraryController.NameRequest("new"))).getCode());
        assertEquals(403, assertThrows(BusinessException.class,
                () -> controller.pin(1, new MediaLibraryController.PinRequest(true))).getCode());
        assertEquals(403, assertThrows(BusinessException.class, () -> controller.delete(1)).getCode());
        verifyNoInteractions(service);
        when(service.list(1, 20, null, null, "created_desc", null, null, true))
                .thenReturn(new MediaLibraryService.Page(List.of(), 0, 1, 20, true, false,
                        new MediaLibraryService.Summary(0, 0)));
        assertTrue(controller.list(1, 20, null, null, "created_desc", null, null).getData().readOnly());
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
