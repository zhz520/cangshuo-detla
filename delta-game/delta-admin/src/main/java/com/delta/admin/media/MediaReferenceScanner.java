package com.delta.admin.media;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Advisory, positive observations only: no result from this scanner authorizes a delete. */
@Component
class MediaReferenceScanner {
    record Reference(String table, String column) {}
    record Result(String status, List<Reference> references, boolean deleteAllowed, String reason) {}
    record PublicSource(String table, String filter, List<String> columns) {}
    record PublicBatch(long nextId, Set<String> paths, boolean partial) {}

    static final List<PublicSource> PUBLIC = List.of(
            new PublicSource("user", " AND deleted=0 AND is_guest=0", List.of("avatar")),
            new PublicSource("player", " AND deleted=0", List.of("avatar", "cover_image", "album_images")),
            new PublicSource("banner", " AND deleted=0 AND status=1", List.of("image_url")),
            new PublicSource("product", " AND deleted=0", List.of("cover_image", "images", "detail", "card_media", "detail_media")),
            new PublicSource("notice", " AND deleted=0 AND status=1", List.of("content")),
            new PublicSource("sys_config", " AND config_key='site_logo'", List.of("config_value")));
    private static final List<Reference> REFERENCES = fields(Map.ofEntries(
            Map.entry("admin", "avatar"), Map.entry("user", "avatar"), Map.entry("player", "avatar cover_image album_images proof_images story"),
            Map.entry("product", "cover_image images description detail card_media detail_media pre_order_notice"),
            Map.entry("category", "icon"), Map.entry("banner", "image_url"), Map.entry("notice", "content"),
            Map.entry("sys_config", "config_value"), Map.entry("content_config", "config_value"),
            Map.entry("chat_message", "content"), Map.entry("review", "content images"),
            Map.entry("order", "extra_fields spec_info"), Map.entry("order_progress", "images content"),
            Map.entry("complaint", "images appeal_images content"), Map.entry("player_account", "qrcode_url"),
            Map.entry("withdraw", "proof_image account_qrcode_snapshot"),
            Map.entry("identity_verification", "front_image back_image"),
            Map.entry("player_homepage_revision", "payload"), Map.entry("lucky_wheel_prize", "icon"),
            Map.entry("user_game_info", "saved_fields"), Map.entry("wechat_article_draft", "content_html cover_url"),
            Map.entry("wechat_material", "url"), Map.entry("wechat_channel_qr", "image_url")));
    // Extract paths only; do not fetch URLs. Absolute links are accepted at import time
    // only when they use one of this tenant's configured host names.
    private static final Pattern LINK = Pattern.compile(
            "(?i)(?<![a-z0-9_.:%/-])((?:https?://|//)[^\\s\"'<>/]+)?"
                    + "(/(?:file|upload)/(?:thumbnail/(?:160|320|640|1080)/)?"
                    + "(?:[a-z0-9][a-z0-9-]{0,47}/)?[0-9]{4}/[0-9]{2}/[0-9]{2}/"
                    + "[a-f0-9-]{32,36}\\.(?:jpe?g|png|gif))(?=$|[^a-z0-9_.%/-])");
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final java.util.concurrent.Semaphore scans = new java.util.concurrent.Semaphore(2);

    MediaReferenceScanner(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    Result scan(MediaPaths.Scope scope, MediaAsset asset) {
        if (!scans.tryAcquire()) return new Result("UNKNOWN", List.of(), false, "SCAN_BUSY");
        try { return scanBounded(scope, asset); }
        finally { scans.release(); }
    }

    private Result scanBounded(MediaPaths.Scope scope, MediaAsset asset) {
        var found = new ArrayList<Reference>();
        boolean incomplete = false;
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(5).toNanos();
        String needle = asset.path().substring(asset.path().lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        for (Reference ref : REFERENCES) {
            if (System.nanoTime() >= deadline || Thread.currentThread().isInterrupted()) {
                incomplete = true;
                break;
            }
            try {
                var match = jdbc.query(conn -> {
                    String column = id(ref.column());
                    var statement = conn.prepareStatement("SELECT " + boundedColumn(ref.column()) + " FROM " + id(ref.table())
                            + " WHERE LOCATE(?, LOWER(" + column + "))>0 LIMIT 21");
                    statement.setQueryTimeout(1);
                    statement.setString(1, needle);
                    return statement;
                }, rows -> {
                    boolean partial = false;
                    for (int i = 0; rows.next(); i++) {
                        if (i == 20 || System.nanoTime() >= deadline) return "PARTIAL";
                        String value = boundedText(rows, 1);
                        if (value == null) { partial = true; continue; }
                        var matches = new LinkedHashSet<String>();
                        collect(value, scope, matches, 0);
                        if (matches.contains(asset.path())) return "HIT";
                    }
                    return partial ? "PARTIAL" : "MISS";
                });
                if ("HIT".equals(match)) found.add(ref);
                else if ("PARTIAL".equals(match)) incomplete = true;
            } catch (DataAccessException error) {
                incomplete = true;
            }
        }
        return new Result(found.isEmpty() ? "UNKNOWN" : "REFERENCED", List.copyOf(found), false,
                incomplete ? "SCAN_INCOMPLETE" : found.isEmpty() ? "COVERAGE_UNPROVEN" : "REFERENCES_FOUND");
    }

    PublicBatch publicBatch(PublicSource source, long after, MediaPaths.Scope scope) {
        var paths = new LinkedHashSet<String>();
        return jdbc.query(connection -> {
            String cols = source.columns().stream().map(MediaReferenceScanner::boundedColumn)
                    .collect(java.util.stream.Collectors.joining(","));
            PreparedStatement statement = connection.prepareStatement("SELECT id," + cols + " FROM "
                    + id(source.table()) + " WHERE id>?" + source.filter() + " ORDER BY id LIMIT 20");
            statement.setQueryTimeout(2);
            statement.setLong(1, after);
            return statement;
        }, rows -> {
            long lastId = 0;
            boolean partial = false;
            while (rows.next()) {
                lastId = rows.getLong(1);
                for (int i = 0; i < source.columns().size(); i++) {
                    String value = boundedText(rows, i + 2);
                    if (value != null) collect(value, scope, paths, 0);
                    else partial = true;
                }
            }
            return new PublicBatch(lastId, paths, partial || paths.size() >= 100);
        });
    }

    private static String boundedText(java.sql.ResultSet rows, int column) throws SQLException {
        try (var reader = rows.getCharacterStream(column)) {
            if (reader == null) return "";
            var body = new StringBuilder();
            char[] chunk = new char[4096];
            for (int n; (n = reader.read(chunk)) > 0;) {
                if (body.length() + n > 131_072) return null;
                body.append(chunk, 0, n);
            }
            return body.toString();
        } catch (java.io.IOException error) {
            throw new SQLException("Media reference read failed", error);
        }
    }

    void collect(String text, MediaPaths.Scope scope, Set<String> paths, int depth) {
        if (depth > 5 || paths.size() >= 100) return;
        String plain = HtmlUtils.htmlUnescape(text).replace("\\/", "/");
        var matcher = LINK.matcher(plain);
        while (paths.size() < 100 && matcher.find()) {
            String absolute = matcher.group(1);
            if (absolute != null && !scope.acceptsHost(absolute)) continue;
            String path = matcher.group(2)
                    .replaceFirst("(?i)^/(?:file|upload)/(?:thumbnail/(?:160|320|640|1080)/)?", "/file/");
            String canonical = scope.legacyCanonical(path);
            if (canonical != null) paths.add(canonical);
        }
        String trimmed = plain.stripLeading();
        if (trimmed.startsWith("[") || trimmed.startsWith("{") || trimmed.startsWith("\"")) {
            try {
                var root = json.readTree(text);
                if (root != null) visit(root, scope, paths, depth + 1);
            } catch (com.fasterxml.jackson.core.JsonProcessingException ignored) {
                // A positive literal match is still useful. Parsing failure never proves absence.
            }
        }
    }

    private void visit(com.fasterxml.jackson.databind.JsonNode node, MediaPaths.Scope scope, Set<String> paths, int depth) {
        if (depth > 5 || paths.size() >= 100) return;
        if (node.isTextual()) collect(node.textValue(), scope, paths, depth);
        if (node.isContainerNode()) node.forEach(child -> visit(child, scope, paths, depth + 1));
    }

    private static String id(String value) { return "`" + value + "`"; }

    private static String boundedColumn(String value) { return "LEFT(" + id(value) + ",131073)"; }

    private static List<Reference> fields(Map<String, String> map) {
        return new java.util.TreeMap<>(map).entrySet().stream()
                .flatMap(entry -> java.util.Arrays.stream(entry.getValue().split(" "))
                        .map(field -> new Reference(entry.getKey(), field))).toList();
    }
}
