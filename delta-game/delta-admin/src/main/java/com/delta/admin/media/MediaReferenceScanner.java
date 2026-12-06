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
import java.util.HashMap;
import java.util.HashSet;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import java.util.function.BooleanSupplier;

/** Counts literal basename references in the routed database; eligibility is a snapshot, not a lock. */
@Component
class MediaReferenceScanner {
    record Reference(String table, String column) {}
    record Result(String status, List<Reference> references, boolean deleteAllowed, String reason,
                  long referenceCount, boolean complete) {}
    private static final Set<String> EXCLUDED = Set.of(
            "media_asset", "operation_log", "schema_migrations", "flyway_schema_history", "databasechangelog", "databasechangeloglock");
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

    private static final Pattern EXTENSION = Pattern.compile("\\.(?:jpe?g|png|gif)", Pattern.CASE_INSENSITIVE);

    /** This run-local snapshot never authorizes a new path or a different tenant. */
    record Snapshot(MediaPaths.Scope scope, Set<String> observed, Map<String, Result> inUse, boolean complete) {
        Result lookup(MediaPaths.Scope current, MediaAsset asset) {
            if (!complete || !scope.equals(current) || !observed.contains(asset.path()))
                return result(List.of(), 0, false, "SCAN_INCOMPLETE");
            var found = inUse.get(basename(asset.path()));
            return found != null ? found : result(List.of(), 0, true, "NO_REFERENCES");
        }

        boolean referenced(String observedPath) {
            return inUse.containsKey(basename(observedPath));
        }

        boolean poster(String observedPath) {
            var result = inUse.get(basename(observedPath));
            return result != null && result.references().stream().anyMatch(ref ->
                    posterTable(ref.table()));
        }
    }

    static boolean posterTable(String table) {
        return "product".equals(table) || "product_sku".equals(table) || "banner".equals(table);
    }

    Snapshot snapshot(MediaPaths.Scope scope, Collection<String> candidates) {
        return snapshot(scope, candidates, () -> false);
    }

    Snapshot snapshot(MediaPaths.Scope scope, Collection<String> candidates, BooleanSupplier stop) {
        var paths = Set.copyOf(candidates);
        if (!Objects.equals(scope.tenant(), TenantContext.currentIdOrNull())
                || !paths.stream().allMatch(scope::owns)) return new Snapshot(scope, paths, Map.of(), false);
        if (paths.isEmpty()) return new Snapshot(scope, paths, Map.of(), true);
        if (!scans.tryAcquire()) return new Snapshot(scope, paths, Map.of(), false);
        try {
            long end = System.nanoTime() + Duration.ofMinutes(2).toNanos();
            return jdbc.execute((ConnectionCallback<Snapshot>) db -> collectSnapshot(db, scope, paths, end, stop));
        } catch (DataAccessException failure) {
            return new Snapshot(scope, paths, Map.of(), false);
        } finally {
            scans.release();
        }
    }

    private static Snapshot collectSnapshot(Connection db, MediaPaths.Scope scope, Set<String> paths, long end, BooleanSupplier stop) {
        try {
            String catalog = db.getCatalog();
            if (!"MySQL".equalsIgnoreCase(db.getMetaData().getDatabaseProductName()) || catalog == null
                    || !canSeeCatalog(db, catalog, end)) return new Snapshot(scope, paths, Map.of(), false);
            var plan = metadata(db, catalog, end);
            if (!plan.supported() || plan.columns().isEmpty()) return new Snapshot(scope, paths, Map.of(), false);
            Set<String> names = new HashSet<>();
            paths.forEach(path -> names.add(basename(path)));
            var matches = new HashMap<String, Match>();
            for (var entry : plan.columns().entrySet()) {
                if (stop.getAsBoolean()) throw new SQLException("Media scan stopped");
                // One forward-only stream per business table, not one query per image.
                var columns = entry.getValue();
                var values = new ArrayList<String>();
                var filters = new ArrayList<String>();
                for (String column : columns) {
                    String expr = "CONVERT(" + checkedId(column) + " USING utf8mb4)";
                    String filter = "REGEXP_LIKE(" + expr + ",'[.](jpg|jpeg|png|gif)','i')";
                    filters.add(filter);
                    values.add("CASE WHEN " + filter + " THEN " + expr + " ELSE NULL END");
                }
                String query = "SELECT /*+ MAX_EXECUTION_TIME(" + Math.min(15000, remainingMillis(end))
                        + ") */ " + String.join(",", values) + " FROM " + checkedId(catalog)
                        + "." + checkedId(entry.getKey()) + " WHERE " + livePredicate(plan, entry.getKey())
                        + "(" + String.join(" OR ", filters) + ")";
                try (var sql = db.prepareStatement(query, java.sql.ResultSet.TYPE_FORWARD_ONLY,
                        java.sql.ResultSet.CONCUR_READ_ONLY)) {
                    sql.setFetchSize(Integer.MIN_VALUE); // Connector/J streaming, not all result rows in memory.
                    sql.setQueryTimeout(Math.max(1, Math.min(15, (remainingMillis(end) + 999) / 1000)));
                    try (var rows = sql.executeQuery()) {
                        while (rows.next()) {
                            remainingMillis(end);
                            if (stop.getAsBoolean()) throw new SQLException("Media scan stopped");
                            for (int i = 0; i < columns.size(); i++) {
                                String value = rows.getString(i+1);
                                if (value == null) continue;
                                var ref = new Reference(entry.getKey(), columns.get(i));
                                for (String name : matches(value, names)) {
                                    var hits = matches.computeIfAbsent(name, ignored -> new Match());
                                    hits.cells++;
                                    hits.locations.add(ref);
                                }
                            }
                        }
                    }
                    if (sql.getWarnings() != null) throw new SQLException("Uncertain media snapshot");
                }
            }
            if (stop.getAsBoolean() || !plan.equals(metadata(db, catalog, end)) || !canSeeCatalog(db, catalog, end))
                return new Snapshot(scope, paths, Map.of(), false);
            var inUse = new HashMap<String, Result>();
            matches.forEach((name, hits) -> inUse.put(name,
                    result(List.copyOf(hits.locations), hits.cells, true, "REFERENCES_FOUND")));
            return new Snapshot(scope, paths, Map.copyOf(inUse), true);
        } catch (SQLException failure) {
            return new Snapshot(scope, paths, Map.of(), false);
        }
    }

    private static class Match {
        long cells;
        final Set<Reference> locations = new LinkedHashSet<>();
    }

    static Set<String> matches(String value, Set<String> names) {
        var hits = new HashSet<String>();
        var matcher = EXTENSION.matcher(value);
        while (matcher.find()) {
            // Same conservative basename semantics as the single-row LOCATE.
            // Test all supported lengths even if an adjacent hex prefix is present.
            for (int count = 32; count <= 36 && count <= matcher.start(); count++) {
                String key = value.substring(matcher.start() - count, matcher.end()).toLowerCase(Locale.ROOT);
                if (names.contains(key)) hits.add(key);
            }
        }
        return hits;
    }

    private static String basename(String path) {
        return path.substring(path.lastIndexOf('/')+1).toLowerCase(Locale.ROOT);
    }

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
                    long[] counts = counts(db, catalog, plan, entry.getKey(), batch, basename, deadline);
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

    private static String livePredicate(Plan plan, String table) {
        if ("user_profile_review".equals(table)) return "`status`='PENDING' AND ";
        if ("lucky_wheel_prize".equals(table)) return "`active`=1 AND ";
        if ("player_homepage_revision".equals(table))
            return "`status` IN ('PENDING_SYSTEM','PENDING_REVIEW') AND ";
        if ("product_sku".equals(table))
            return "EXISTS (SELECT 1 FROM `product` WHERE `product`.`id`=`product_sku`.`product_id` AND `product`.`deleted`=0) AND ";
        boolean softDeleted = plan.schema().stream().anyMatch(field -> table.equals(field.table())
                && "deleted".equals(field.column()) && SCALARS.contains(field.type()));
        return softDeleted ? "COALESCE(`deleted`,0)<>1 AND " : "";
    }

    private static long[] counts(Connection db, String catalog, Plan plan, String table, List<String> columns,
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
                + " FROM " + checkedId(catalog) + "." + checkedId(table) + " WHERE " + livePredicate(plan, table) + "1=1";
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
