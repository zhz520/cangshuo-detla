package com.delta.admin.media;

import com.delta.common.tenant.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MediaReferenceScannerTest {
    private static final String CATALOG = "delta_fixture";
    private static final String BASENAME = "0123456789abcdef0123456789abcdef.jpg";
    private static final MediaPaths.Scope SHARED = new MediaPaths.Scope(Path.of("alpha"), "alpha", Set.of());

    @Test
    void discoversNewFieldsCountsCellsAndReturnsOnlyLocations() throws Exception {
        var f = new Fixture("GRANT SELECT, INSERT ON `delta_fixture`.* TO `app`@`localhost`");
        String[][] plan = {{"blog`draft", "rich_html", "longtext"}, {"blog`draft", "payload", "json"},
                {"blog`draft", "numeric", "bigint"}, {"media_asset", "path", "varchar"},
                {"schema_migrations", "artifact", "text"}, {"wizard", "notes", "varchar"}};
        f.metadata(plan, plan);
        var draft = f.counts("blog``draft", 4, 3);
        f.counts("wizard", 0);

        var result = f.run();
        assertEquals("REFERENCED", result.status());
        assertEquals("REFERENCES_FOUND", result.reason());
        assertEquals(7, result.referenceCount());
        assertEquals(List.of(new MediaReferenceScanner.Reference("blog`draft", "rich_html"),
                new MediaReferenceScanner.Reference("blog`draft", "payload")), result.references());
        assertTrue(result.complete());
        assertFalse(result.deleteAllowed());
        verify(draft).setString(1, BASENAME);
        verify(draft).setString(2, BASENAME);
        verify(draft).setQueryTimeout(intThat(value -> value >= 1 && value <= 2));
        verify(f.db, never()).prepareStatement(contains("FROM `delta_fixture`.`media_asset`"));
        verify(f.db, never()).prepareStatement(contains("FROM `delta_fixture`.`schema_migrations`"));
    }

    @Test
    void aCompleteZeroIsEligibleOnlyAtScanTime() throws Exception {
        var f = new Fixture("GRANT ALL PRIVILEGES ON `delta_fixture`.* TO `app`@`localhost`");
        String[][] plan = {{"notice", "content", "text"}};
        f.metadata(plan, plan);
        f.counts("notice", 0);
        var result = f.run();
        assertTrue(result.complete());
        assertEquals("NONE", result.status());
        assertEquals("NO_REFERENCES", result.reason());
        assertEquals(0, result.referenceCount());
        assertTrue(result.deleteAllowed());
    }

    @Test
    void acceptsEscapedSchemaGrantButDoesNotInferOtherWildcardOrRevokedCoverage() throws Exception {
        String[][] plan = {{"notice", "content", "text"}};
        var escaped = new Fixture("GRANT SELECT ON `delta\\_fixture`.* TO `app`@`localhost`");
        escaped.metadata(plan, plan);
        escaped.counts("notice", 0);
        assertTrue(escaped.run().complete());

        var wildcard = new Fixture("GRANT SELECT ON `delta_%`.* TO `app`@`localhost`");
        wildcard.metadata(plan, plan);
        wildcard.counts("notice", 0);
        assertIncomplete(wildcard.run(), 0);

        var revoked = new Fixture("GRANT SELECT ON *.* TO `app`@`localhost`",
                "REVOKE SELECT ON `delta_fixture`.* FROM `app`@`localhost`");
        revoked.metadata(plan, plan);
        revoked.counts("notice", 0);
        assertIncomplete(revoked.run(), 0);
    }

    @Test
    void restrictedMetadataAndUnsupportedFieldsCannotProveCompleteness() throws Exception {
        var limited = new Fixture("GRANT SELECT ON `delta_fixture`.`notice` TO `app`@`localhost`");
        String[][] plan = {{"notice", "content", "text"}};
        limited.metadata(plan, plan);
        limited.counts("notice", 0);
        assertIncomplete(limited.run(), 0);

        var unsupported = new Fixture("GRANT SELECT ON *.* TO `app`@`localhost`");
        String[][] withBlob = {{"notice", "content", "text"}, {"notice", "cached_body", "blob"}};
        unsupported.metadata(withBlob, withBlob);
        unsupported.counts("notice", 1);
        assertIncomplete(unsupported.run(), 1);
    }

    @Test
    void timeoutKeepsOnlyConfirmedCountsAndSchemaDriftCannotPass() throws Exception {
        var timeout = new Fixture("GRANT SELECT ON `delta_fixture`.* TO `app`@`localhost`");
        String[][] plan = {{"notice", "content", "text"}, {"product", "data", "json"}};
        timeout.metadata(plan, plan);
        timeout.counts("notice", 2);
        when(timeout.db.prepareStatement(contains("FROM `delta_fixture`.`product`")))
                .thenThrow(new java.sql.SQLTimeoutException("synthetic timeout"));
        assertIncomplete(timeout.run(), 2);

        var drift = new Fixture("GRANT SELECT ON `delta_fixture`.* TO `app`@`localhost`");
        drift.metadata(plan, new String[][]{{"notice", "body", "text"}, {"product", "data", "json"}});
        drift.counts("notice", 0);
        drift.counts("product", 0);
        assertIncomplete(drift.run(), 0);
    }

    @Test
    void refusesWrongTenantBeforeCheckingOutConnection() throws Exception {
        var f = new Fixture("GRANT SELECT ON `delta_fixture`.* TO `app`@`localhost`");
        try (var ignored = TenantContext.open("beta")) {
            assertIncomplete(f.scanner.scan(SHARED, asset()), 0);
        }
        verifyNoInteractions(f.dataSource);
    }

    private static void assertIncomplete(MediaReferenceScanner.Result result, long count) {
        assertFalse(result.complete());
        assertFalse(result.deleteAllowed());
        assertEquals(count, result.referenceCount());
        assertEquals("SCAN_INCOMPLETE", result.reason());
        assertEquals(count > 0 ? "REFERENCED" : "UNKNOWN", result.status());
    }

    private static MediaAsset asset() {
        var now = LocalDateTime.now();
        return MediaAsset.fromRow(5, "/file/alpha/2026/01/02/" + BASENAME.toUpperCase(java.util.Locale.ROOT),
                "test.jpg", 1, 1, 1, "image/jpeg", false, now, now);
    }

    private static final class Fixture {
        final DataSource dataSource = mock(DataSource.class);
        final Connection db = mock(Connection.class);
        final MediaReferenceScanner scanner = new MediaReferenceScanner(new JdbcTemplate(dataSource));

        Fixture(String... grants) throws SQLException {
            var capabilities = mock(DatabaseMetaData.class);
            when(dataSource.getConnection()).thenReturn(db);
            when(db.getMetaData()).thenReturn(capabilities);
            when(db.getCatalog()).thenReturn(CATALOG);
            when(capabilities.getDatabaseProductName()).thenReturn("MySQL");
            var statement = mock(PreparedStatement.class);
            when(db.prepareStatement("SHOW GRANTS")).thenReturn(statement);
            when(statement.executeQuery()).thenAnswer(call -> rows(java.util.Arrays.stream(grants)
                    .map(grant -> new String[]{grant}).toArray(String[][]::new)));
        }

        void metadata(String[][] before, String[][] after) throws SQLException {
            var statement = mock(PreparedStatement.class);
            when(db.prepareStatement(contains("FROM INFORMATION_SCHEMA.TABLES"))).thenReturn(statement);
            var first = rows(before);
            var second = rows(after);
            when(statement.executeQuery()).thenReturn(first, second);
        }

        PreparedStatement counts(String quotedTable, long... values) throws SQLException {
            var statement = mock(PreparedStatement.class);
            var result = mock(ResultSet.class);
            when(result.next()).thenReturn(true, false);
            for (int i = 0; i < values.length; i++) when(result.getLong(i + 1)).thenReturn(values[i]);
            when(statement.executeQuery()).thenReturn(result);
            when(db.prepareStatement(argThat(sql -> sql != null && sql.contains("LOCATE(CAST(? AS BINARY)")
                    && sql.contains(" FROM `" + CATALOG + "`.`" + quotedTable + "`")))).thenReturn(statement);
            return statement;
        }

        MediaReferenceScanner.Result run() {
            try (var ignored = TenantContext.open("alpha")) {
                return scanner.scan(SHARED, asset());
            }
        }

        private static ResultSet rows(String[][] values) throws SQLException {
            var rows = mock(ResultSet.class);
            var index = new java.util.concurrent.atomic.AtomicInteger(-1);
            when(rows.next()).thenAnswer(call -> index.incrementAndGet() < values.length);
            when(rows.getString(anyInt())).thenAnswer(call -> values[index.get()][(Integer)call.getArgument(0) - 1]);
            return rows;
        }
    }
}
