package com.delta.admin.runtime;

import com.delta.common.exception.BusinessException;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantProperties;
import com.delta.common.tenant.TenantRegistry;
import com.delta.platform.PlatformService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import java.sql.ResultSet;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class TenantResourceStatsTest {
    @TempDir Path root;

    @Test
    @EnabledOnOs(OS.LINUX)
    void sharedCountsOnlyChosenTenantAndDoesNotFollowSymlinksOrPrivatePaths() throws Exception {
        Path a = Files.createDirectories(root.resolve("jax/2026/12"));
        Path b = Files.createDirectories(root.resolve("751"));
        Files.write(a.resolve("one.JPG"), new byte[30]);
        Files.write(a.resolve("note.pdf"), new byte[13]);
        Files.write(b.resolve("other.png"), new byte[90]);
        Files.write(Files.createDirectories(root.resolve("jax/.thumbnails")).resolve("cache.jpg"), new byte[12]);
        Files.write(Files.createDirectories(root.resolve("jax/private")).resolve("should-not-count.jpg"), new byte[12]);
        Files.createSymbolicLink(a.resolve("fake"), b);
        Files.createSymbolicLink(a.resolve("fake.png"), b.resolve("other.png"));
        Files.createSymbolicLink(root.resolve("742"), b);

        assertEquals(new TenantResourceStats.FilesTotal(2, 43, 1, 30), TenantResourceStats.countUploads(root, "jax"));
        assertEquals(new TenantResourceStats.FilesTotal(1, 90, 1, 90), TenantResourceStats.countUploads(root, "751"));
        assertEquals(new TenantResourceStats.FilesTotal(0, 0, 0, 0), TenantResourceStats.countUploads(root, "747"));
        assertThrows(java.io.IOException.class, () -> TenantResourceStats.countUploads(root, "742"));
        assertThrows(IllegalArgumentException.class, () -> TenantResourceStats.countUploads(root, "../751"));
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void cacheAndSqlStayBoundToVerifiedScope() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PlatformService platform = mock(PlatformService.class);
        when(platform.features()).thenReturn(List.of(feature(true, true), feature(false, true), feature(true, false)));
        AtomicLong now = new AtomicLong();
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        var a = new TenantProperties.Tenant();
        a.setActive(true);
        a.setHosts(List.of("jax.test"));
        var b = new TenantProperties.Tenant();
        b.setActive(true);
        b.setHosts(List.of("new.test"));
        props.setTenants(java.util.Map.of("jax", a, "751", b));
        var tenants = new TenantRegistry(props);
        Files.write(Files.createDirectories(root.resolve("jax")).resolve("file.pdf"), new byte[2]);
        Files.write(Files.createDirectories(root.resolve("751")).resolve("file.png"), new byte[5]);

        when(jdbc.queryForObject(anyString(), any(RowMapper.class))).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            assertTrue(sql.contains("TABLE_SCHEMA = DATABASE()"));
            assertTrue(sql.contains("TABLE_TYPE = 'BASE TABLE'"));
            assertFalse(sql.contains("jax"));
            ResultSet row = mock(ResultSet.class);
            when(row.getLong("table_count")).thenReturn(TenantContext.requireId().equals("jax") ? 11L : 20L);
            when(row.getLong("byte_count")).thenReturn(30L);
            RowMapper<?> mapper = invocation.getArgument(1);
            return mapper.mapRow(row, 0);
        });
        var service = new TenantResourceStats(jdbc, tenants, platform, root, now::get);
        assertThrows(BusinessException.class, service::current);
        assertThrows(BusinessException.class, () -> TenantContext.callAs("unknown", service::current));
        assertEquals(new TenantResourceStats.Summary(1, 11, 30, 1, 2, 0, 0), TenantContext.callAs("jax", service::current));
        Files.write(root.resolve("jax/file.pdf"), new byte[10]);
        assertEquals(2, TenantContext.callAs("jax", service::current).attachmentBytes());
        assertEquals(new TenantResourceStats.Summary(1, 20, 30, 1, 5, 1, 5), TenantContext.callAs("751", service::current));
        now.set(TimeUnit.SECONDS.toNanos(61));
        assertEquals(10, TenantContext.callAs("jax", service::current).attachmentBytes());
        verify(jdbc, times(3)).queryForObject(anyString(), any(RowMapper.class));
    }

    private static PlatformService.FeatureView feature(boolean entitled, boolean enabled) {
        return new PlatformService.FeatureView("feature","功能","",false,null,null,"1.0.0",List.of(),
                "",List.of(),"READY",entitled,enabled,"",null,null,false);
    }
}
