package com.delta.admin.media;

import com.delta.common.tenant.TenantContext;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;

/** Counts literal basename references in the routed database; eligibility is a snapshot, not a lock. */
@Component
class MediaReferenceScanner {
    record Reference(String table, String column) {}
    record Result(String status, List<Reference> references, boolean deleteAllowed, String reason,
                  long referenceCount, boolean complete) {}
    private static final Set<String> EXCLUDED = Set.of(
            "media_asset", "schema_migrations", "flyway_schema_history", "databasechangelog", "databasechangeloglock");
    private static final Set<String> SEARCHABLE = Set.of(
            "char", "varchar", "tinytext", "text", "mediumtext", "longtext", "json", "enum", "set");
    private static final Set<String> SCALARS = Set.of(
            "bit", "tinyint", "smallint", "mediumint", "int", "bigint", "decimal", "float", "double",
            "date", "datetime", "time", "timestamp", "year");
    private static final long BUDGET_NANOS = Duration.ofSeconds(5).toNanos();
    private static final int MAX_METADATA_ROWS = 4096;
    private static final int MAX_FIELDS_PER_QUERY = 64;
    private static final Pattern BASENAME = Pattern.compile("[a-fA-F0-9-]{32,36}\\.(?i:jpe?g|png|gif)");
    private static final Pattern GRANT = Pattern.compile("^GRANT ([A-Z ,_]+) ON (.+) TO .+$");
    private final JdbcTemplate jdbc;
    private final Semaphore scans = new Semaphore(2);

    MediaReferenceScanner(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    Result scan(MediaPaths.Scope scope, MediaAsset asset) {
        if (!Objects.equals(scope.tenant(), TenantContext.currentIdOrNull()) || !scope.owns(asset.path()))
            return result(List.of(), 0, false, "SCAN_INCOMPLETE");
        String basename = asset.path().substring(asset.path().lastIndexOf('/') + 1);
        if (!BASENAME.matcher(basename).matches()) return result(List.of(), 0, false, "SCAN_INCOMPLETE");
        if (!scans.tryAcquire()) return result(List.of(), 0, false, "SCAN_INCOMPLETE");
        long deadline = System.nanoTime() + BUDGET_NANOS;
        try {
            return jdbc.execute((ConnectionCallback<Result>) connection ->
                    scanConnection(connection, basename.toLowerCase(Locale.ROOT), deadline));
        } catch (DataAccessException error) {
            return result(List.of(), 0, false, "SCAN_INCOMPLETE");
        } finally {
            scans.release();
        }
    }

    private static Result scanConnection(Connection db, String basename, long deadline) {
        var found = new ArrayList<Reference>();
        long total = 0;
        boolean complete = false;
        try {
            if (!"MySQL".equalsIgnoreCase(db.getMetaData().getDatabaseProductName()))
                return result(found, total, false, "SCAN_INCOMPLETE");
            String catalog = db.getCatalog();
            if (catalog == null || catalog.isBlank()) return result(found, total, false, "SCAN_INCOMPLETE");
            // INFORMATION_SCHEMA can silently omit inaccessible tables/columns. Only
            // a direct read grant covering the schema (or unrestricted global read)
            // suffices; role-only/partial privileges stay advisory.
            boolean readable = canSeeCatalog(db, catalog, deadline);
            var plan = metadata(db, catalog, deadline);
            if (plan.columns().isEmpty()) return result(found, total, false, "SCAN_INCOMPLETE");
            for (var entry : plan.columns().entrySet()) {
                var columns = entry.getValue();
                for (int offset = 0; offset < columns.size(); offset += MAX_FIELDS_PER_QUERY) {
                    var batch = columns.subList(offset, Math.min(offset + MAX_FIELDS_PER_QUERY, columns.size()));
                    long[] counts = counts(db, catalog, entry.getKey(), batch, basename, deadline);
                    for (int i = 0; i < counts.length; i++) {
                        if (counts[i] == 0) continue;
                        total = Math.addExact(total, counts[i]);
                        found.add(new Reference(entry.getKey(), batch.get(i)));
                    }
                }
            }
            // If metadata changed during the scan, the observed counts are still
            // useful positives, but they are not a complete snapshot.
            complete = readable && plan.supported() && plan.equals(metadata(db, catalog, deadline))
                    && canSeeCatalog(db, catalog, deadline);
            remainingMillis(deadline);
        } catch (SQLException | ArithmeticException error) {
            complete = false;
        }
        return result(found, total, complete,
                !complete ? "SCAN_INCOMPLETE" : total == 0 ? "NO_REFERENCES" : "REFERENCES_FOUND");
    }

    private record Plan(Map<String, List<String>> columns, List<SchemaField> schema, boolean supported) {}
    private record SchemaField(String table, String column, String type) {}

    private static Plan metadata(Connection db, String catalog, long deadline) throws SQLException {
        var fields = new ArrayList<SchemaField>();
        var searchable = new LinkedHashMap<String, List<String>>();
        boolean supported = true;
        try (var sql = statement(db, "SELECT " + hint(deadline) + """
                t.TABLE_NAME,c.COLUMN_NAME,c.DATA_TYPE
                FROM INFORMATION_SCHEMA.TABLES t
                LEFT JOIN INFORMATION_SCHEMA.COLUMNS c
                  ON c.TABLE_SCHEMA=t.TABLE_SCHEMA AND c.TABLE_NAME=t.TABLE_NAME
                WHERE t.TABLE_SCHEMA=? AND t.TABLE_TYPE='BASE TABLE'
                ORDER BY t.TABLE_NAME,c.ORDINAL_POSITION LIMIT 4097
                """, deadline)) {
            sql.setString(1, catalog);
            try (var rows = sql.executeQuery()) {
                while (rows.next()) {
                    remainingMillis(deadline);
                    if (fields.size() >= MAX_METADATA_ROWS) throw new SQLException("Media scan metadata limit");
                    String table = rows.getString(1);
                    String column = rows.getString(2);
                    String type = rows.getString(3);
                    checkedId(table);
                    if (!EXCLUDED.contains(table.toLowerCase(Locale.ROOT))) {
                        if (column == null || type == null) throw new SQLException("Missing media scan column metadata");
                        checkedId(column);
                        type = type.toLowerCase(Locale.ROOT);
                        if (SEARCHABLE.contains(type)) searchable.computeIfAbsent(table, ignored -> new ArrayList<>()).add(column);
                        else if (!SCALARS.contains(type)) supported = false;
                    }
                    fields.add(new SchemaField(table, column, type));
                }
            }
        }
        return new Plan(searchable, List.copyOf(fields), supported);
    }

    private static long[] counts(Connection db, String catalog, String table, List<String> columns,
                                 String basename, long deadline) throws SQLException {
        var projections = new ArrayList<String>();
        for (String column : columns) {
            // No row contents leave MySQL. One hit per row/column, even if
            // a JSON/HTML field repeats the URL. Same-basename foreign links
            // are deliberately conservative positives.
            projections.add("COUNT(CASE WHEN LOCATE(CAST(? AS BINARY),"
                    + "CAST(LOWER(CONVERT(" + checkedId(column) + " USING utf8mb4)) AS BINARY))>0 THEN 1 END)");
        }
        String query = "SELECT " + hint(deadline) + String.join(",", projections)
                + " FROM " + checkedId(catalog) + "." + checkedId(table);
        try (var sql = statement(db, query, deadline)) {
            for (int i = 0; i < columns.size(); i++) sql.setString(i + 1, basename);
            try (var rows = sql.executeQuery()) {
                if (!rows.next()) throw new SQLException("Missing media scan count");
                var values = new long[columns.size()];
                for (int i = 0; i < values.length; i++) {
                    values[i] = rows.getLong(i + 1);
                    if (rows.wasNull() || values[i] < 0) throw new SQLException("Invalid media scan count");
                }
                if (rows.next() || sql.getWarnings() != null) throw new SQLException("Uncertain media scan result");
                remainingMillis(deadline);
                return values;
            }
        }
    }

    private static boolean canSeeCatalog(Connection db, String catalog, long deadline) throws SQLException {
        boolean direct = false, global = false, revoke = false;
        String exact = checkedId(catalog) + ".*";
        String escapedPattern = checkedId(catalog.replace("_", "\\_").replace("%", "\\%")) + ".*";
        try (var sql = statement(db, "SHOW GRANTS", deadline); var rows = sql.executeQuery()) {
            while (rows.next()) {
                remainingMillis(deadline);
                String line = rows.getString(1);
                if (line == null) return false;
                if (line.startsWith("REVOKE ")) { revoke = true; continue; }
                var match = GRANT.matcher(line);
                if (!match.matches()) continue;
                String privs = match.group(1);
                if (!"ALL PRIVILEGES".equals(privs) && !List.of(privs.split(",\\s*")).contains("SELECT"))
                    continue;
                String target = match.group(2);
                if (exact.equals(target) || escapedPattern.equals(target)) direct = true;
                if ("*.*".equals(target)) global = true;
            }
        }
        return (direct || global) && !revoke;
    }

    private static int remainingMillis(long deadline) throws SQLException {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0 || Thread.currentThread().isInterrupted()) throw new SQLException("Media scan deadline");
        return (int) (1 + (remaining - 1) / 1_000_000);
    }

    private static String hint(long deadline) throws SQLException {
        return "/*+ MAX_EXECUTION_TIME(" + Math.min(1000, remainingMillis(deadline)) + ") */ ";
    }

    private static PreparedStatement statement(Connection db, String query, long deadline) throws SQLException {
        int timeout = Math.max(1, Math.min(2, (remainingMillis(deadline) + 999) / 1000));
        var sql = db.prepareStatement(query);
        try {
            sql.setQueryTimeout(timeout);
            return sql;
        } catch (SQLException error) {
            try { sql.close(); } catch (SQLException cleanup) { error.addSuppressed(cleanup); }
            throw error;
        }
    }

    private static String checkedId(String value) throws SQLException {
        if (value == null || value.isEmpty() || value.codePointCount(0, value.length()) > 64
                || value.codePoints().anyMatch(Character::isISOControl)) throw new SQLException("Invalid media schema identifier");
        return id(value);
    }

    private static Result result(List<Reference> found, long total, boolean complete, String reason) {
        boolean none = complete && total == 0;
        return new Result(none ? "NONE" : total == 0 ? "UNKNOWN" : "REFERENCED",
                List.copyOf(found), none, reason, total, complete);
    }

    private static String id(String value) { return "`" + value.replace("`", "``") + "`"; }
}
