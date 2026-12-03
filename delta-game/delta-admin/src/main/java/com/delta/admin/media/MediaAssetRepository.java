package com.delta.admin.media;

import com.delta.common.exception.BusinessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.LocalDateTime;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;

@Repository
class MediaAssetRepository {
    private static final String FIELDS = "id,path,name,size_bytes,width,height,mime,pinned,created_at,updated_at";
    private static final RowMapper<MediaAsset> ROW = (r, row) -> MediaAsset.fromRow(r.getLong("id"),
            r.getString("path"), r.getString("name"), r.getLong("size_bytes"), r.getInt("width"),
            r.getInt("height"), r.getString("mime"), r.getBoolean("pinned"),
            r.getObject("created_at", java.time.LocalDateTime.class), r.getObject("updated_at", java.time.LocalDateTime.class));
    private final JdbcTemplate jdbc;

    MediaAssetRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    record Matches(List<MediaAsset> records, long total) {}

    MediaLibraryService.Summary summary(MediaPaths.Scope scope) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) AS total_count,COALESCE(SUM(size_bytes),0) AS total_bytes
                FROM media_asset WHERE path REGEXP ?
                """, (row, rowNum) -> new MediaLibraryService.Summary(row.getLong("total_count"), row.getLong("total_bytes")),
                scope.sqlPattern());
    }

    Matches list(MediaPaths.Scope scope, int page, int size, String keyword, Boolean pinned,
                 MediaLibraryService.Sort sort, LocalDateTime from, LocalDateTime until, long unfilteredCount) {
        // SQL enforces the owned namespace before LIMIT/COUNT; the Java check protects
        // against an inconsistent/case-insensitive schema or a damaged catalogue.
        var filter = new StringBuilder(" WHERE path REGEXP ?");
        var args = new ArrayList<Object>();
        args.add(scope.sqlPattern());
        if (keyword != null && !keyword.isBlank()) {
            filter.append(" AND (LOCATE(LOWER(?), LOWER(name)) > 0 OR LOCATE(LOWER(?), LOWER(path)) > 0)");
            args.add(keyword.strip());
            args.add(keyword.strip());
        }
        if (pinned != null) {
            filter.append(" AND pinned=?");
            args.add(pinned);
        }
        if (from != null) {
            filter.append(" AND created_at>=?");
            args.add(from);
        }
        if (until != null) {
            filter.append(" AND created_at<?");
            args.add(until);
        }
        long count = args.size() == 1 ? unfilteredCount
                : jdbc.queryForObject("SELECT COUNT(*) FROM media_asset" + filter, Long.class, args.toArray());
        if (count == 0 || (page - 1L) * size >= count) return new Matches(List.of(), count);
        String order = switch (sort) {
            case CREATED_DESC -> "created_at DESC,id DESC";
            case SIZE_DESC -> "size_bytes DESC,id DESC";
            case SIZE_ASC -> "size_bytes ASC,id DESC";
        };
        args.add(size);
        args.add((page - 1L) * size);
        var rows = jdbc.query("SELECT " + FIELDS + " FROM media_asset" + filter
                + " ORDER BY " + order + " LIMIT ? OFFSET ?", ROW, args.toArray());
        if (rows.stream().anyMatch(asset -> !scope.owns(asset.path())))
            throw new BusinessException(503, "媒体目录归属校验失败");
        return new Matches(rows, count);
    }

    MediaAsset require(MediaPaths.Scope scope, long id, boolean lock) {
        if (id <= 0) throw notFound();
        return jdbc.query("SELECT " + FIELDS + " FROM media_asset WHERE id=?" + (lock ? " FOR UPDATE" : ""),
                ROW, id).stream().filter(asset -> scope.owns(asset.path())).findFirst().orElseThrow(MediaAssetRepository::notFound);
    }

    MediaAsset insert(MediaPaths.Scope scope, String path, String name, long bytes, int width, int height,
                      String mime, boolean pinned) {
        if (!scope.owns(path)) throw notFound();
        jdbc.update("INSERT INTO media_asset(path,name,size_bytes,width,height,mime,pinned) VALUES (?,?,?,?,?,?,?)",
                path, name, bytes, width, height, mime, pinned);
        return jdbc.queryForObject("SELECT " + FIELDS + " FROM media_asset WHERE path=?", ROW, path);
    }

    void pin(MediaAsset asset, boolean pinned) {
        if (asset.pinned() != pinned)
            jdbc.update("UPDATE media_asset SET pinned=?,updated_at=GREATEST(updated_at,CURRENT_TIMESTAMP) WHERE id=?", pinned, asset.id());
    }

    void rename(MediaAsset asset, String name) {
        if (!asset.name().equals(name))
            jdbc.update("UPDATE media_asset SET name=?,updated_at=GREATEST(updated_at,CURRENT_TIMESTAMP) WHERE id=?", name, asset.id());
    }

    void delete(MediaAsset asset) {
        if (jdbc.update("DELETE FROM media_asset WHERE id=? AND path=?", asset.id(), asset.path()) != 1)
            throw notFound();
    }

    List<Long> maintenanceIds(MediaPaths.Scope scope, boolean cleanup, long targetBytes, long after, int limit) {
        if (cleanup) return jdbc.queryForList("""
                SELECT id FROM media_asset WHERE id>? AND path REGEXP ? AND pinned=FALSE
                AND created_at<=TIMESTAMPADD(HOUR,-24,CURRENT_TIMESTAMP)
                AND updated_at<=TIMESTAMPADD(HOUR,-24,CURRENT_TIMESTAMP)
                ORDER BY id LIMIT ?
                """, Long.class, after, scope.sqlPattern(), limit);
        return jdbc.queryForList("""
                SELECT id FROM media_asset WHERE id>? AND path REGEXP ? AND size_bytes>?
                ORDER BY id LIMIT ?
                """, Long.class, after, scope.sqlPattern(), targetBytes, limit);
    }

    void updateEncoding(MediaAsset asset, long bytes, int width, int height) {
        if (asset.sizeBytes() != bytes || asset.width() != width || asset.height() != height)
            updateContent(asset, bytes, width, height);
    }

    void updateContent(MediaAsset asset, long bytes, int width, int height) {
        jdbc.update("""
                UPDATE media_asset SET size_bytes=?,width=?,height=?,
                  updated_at=GREATEST(TIMESTAMPADD(SECOND,1,updated_at),CURRENT_TIMESTAMP) WHERE id=?
                """, bytes, width, height, asset.id());
    }

    boolean alreadyIndexed(String path) {
        return Boolean.TRUE.equals(jdbc.query("SELECT 1 FROM media_asset WHERE path=?",
                (org.springframework.jdbc.core.ResultSetExtractor<Boolean>) java.sql.ResultSet::next, path));
    }

    void importHistorical(String path, String name, long bytes, int width, int height, String mime,
                          java.time.LocalDateTime fileTime) {
        // Don't update a previously imported row or reset its pin/retention state.
        jdbc.update("""
                INSERT INTO media_asset(path,name,size_bytes,width,height,mime,created_at,updated_at)
                VALUES (?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE id=id
                """, path, name, bytes, width, height, mime, fileTime, fileTime);
    }

    long oldUnpinned(MediaPaths.Scope scope) {
        Long count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM media_asset
                WHERE pinned=FALSE AND path REGEXP ?
                  AND created_at <= TIMESTAMPADD(HOUR,-24,CURRENT_TIMESTAMP)
                  AND updated_at <= TIMESTAMPADD(HOUR,-24,CURRENT_TIMESTAMP)
                """, Long.class, scope.sqlPattern());
        return count == null ? 0 : count;
    }

    private static BusinessException notFound() { return new BusinessException(404, "媒体不存在"); }
}
