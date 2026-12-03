package com.delta.admin.media;

import com.delta.common.security.service.StaffPermissions;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantProperties;
import com.delta.common.tenant.TenantRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MediaLibraryListingTest {
    @TempDir Path root;

    @Test
    void summaryIsTenantWideAndDateRangeSortAndPageAreIndependent() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:media-list-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("""
                CREATE TABLE media_asset(
                    id BIGINT PRIMARY KEY, path VARCHAR(512) NOT NULL, name VARCHAR(200) NOT NULL,
                    size_bytes BIGINT NOT NULL, width INT NOT NULL, height INT NOT NULL,
                    mime VARCHAR(64) NOT NULL, pinned BOOL NOT NULL, created_at DATETIME NOT NULL,
                    updated_at DATETIME NOT NULL
                )
                """);
        var properties = new TenantProperties();
        properties.setEnabled(true);
        var alpha = new TenantProperties.Tenant();
        alpha.setHosts(List.of("alpha.test"));
        properties.setTenants(Map.of("alpha", alpha));
        var paths = new MediaPaths(root.toString(), new TenantRegistry(properties), "/file/", "");
        var media = new MediaLibraryService(new MediaAssetRepository(jdbc), paths, mock(MediaReferenceScanner.class), 500);
        insert(jdbc, 1, "alpha", "photo", 3_000_000_000L, true, "2026-01-02T00:00:00");
        insert(jdbc, 2, "alpha", "photo", 20, true, "2026-01-02T23:59:59");
        insert(jdbc, 3, "alpha", "photo", 20, true, "2026-01-02T12:00:00");
        insert(jdbc, 4, "alpha", "out-of-range", 99, false, "2026-01-03T00:00:00");
        insert(jdbc, 5, "beta", "foreign", 777, true, "2026-01-02T12:00:00");
        insert(jdbc, 6, "alpha/.private", "private", 888, true, "2026-01-02T12:00:00");
        var day = LocalDate.of(2026, 1, 2);
        try (var ignored = TenantContext.open("alpha")) {
            var largest = media.list(1, 2, "photo", true, "size_desc", day, day, false);
            assertEquals(3, largest.total());
            assertEquals(new MediaLibraryService.Summary(4, 3_000_000_139L), largest.summary());
            assertEquals(List.of(1L, 3L), ids(largest));
            assertTrue(largest.deletionEnabled());

            assertEquals(List.of(2L), ids(media.list(2, 2, "photo", true, "size_desc", day, day, false)));
            assertEquals(List.of(3L, 2L, 1L), ids(media.list(1, 10, null, null, "size_asc", null, day, false)));
            assertEquals(List.of(4L, 2L, 3L, 1L), ids(media.list(1, 10, null, null, "created_desc", null, null, false)));
            var noMatch = media.list(1, 10, "nothing", null, "created_desc", null, null, false);
            assertEquals(0, noMatch.total());
            assertEquals(largest.summary(), noMatch.summary());
        }
    }

    @Test
    void httpBindsOptionalPinnedAndRejectsInvalidInputsBeforeStorage() throws Exception {
        var permissions = mock(StaffPermissions.class);
        when(permissions.forStaff(7L, "ADMIN")).thenReturn(List.of("*"));
        var assets = mock(MediaAssetRepository.class);
        var paths = new MediaPaths(root.toString(), new TenantRegistry(new TenantProperties()), "/file/", "");
        var media = spy(new MediaLibraryService(assets, paths, mock(MediaReferenceScanner.class), 500));
        doReturn(null).when(media).upload(any(), anyBoolean());
        var mvc = MockMvcBuilders.standaloneSetup(new MediaLibraryController(media, permissions,
                mock(MediaMaintenance.class), mock(MediaDeletion.class))).build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                Map.of("userId", 7L, "userType", "ADMIN"), null, "ROLE_ADMIN"));
        try {
            mvc.perform(get("/admin/media").param("createdFrom", "2026-02-30")).andExpect(status().isBadRequest());
            mvc.perform(get("/admin/media").param("createdFrom", "2026-01-03").param("createdTo", "2026-01-02"))
                    .andExpect(status().isBadRequest());
            mvc.perform(get("/admin/media").param("sort", "size DESC;DROP TABLE media_asset")).andExpect(status().isBadRequest());
            var file = new org.springframework.mock.web.MockMultipartFile("file", "fixture.png", "image/png", new byte[]{1});
            mvc.perform(multipart("/admin/media/upload").file(file)).andExpect(status().isOk());
            mvc.perform(multipart("/admin/media/upload").file(file).param("pinned", "true")).andExpect(status().isOk());
            mvc.perform(multipart("/admin/media/upload").file(file).param("pinned", "maybe")).andExpect(status().isBadRequest());
            verify(media).upload(file, false);
            verify(media).upload(file, true);
            verifyNoInteractions(assets);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static List<Long> ids(MediaLibraryService.Page page) {
        return page.records().stream().map(MediaAsset::id).toList();
    }

    private static void insert(JdbcTemplate jdbc, long id, String tenant, String name, long size, boolean pinned,
                               String created) {
        var time = LocalDateTime.parse(created);
        String file = "/file/" + tenant + "/2026/01/02/" + "%032x".formatted(id) + ".png";
        jdbc.update("INSERT INTO media_asset VALUES (?,?,?,?,?,?,?,?,?,?)",
                id, file, name, size, 1, 1, "image/png", pinned, time, time);
    }
}
