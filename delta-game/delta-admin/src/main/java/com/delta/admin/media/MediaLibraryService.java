package com.delta.admin.media;

import com.delta.common.exception.BusinessException;
import com.delta.common.file.service.BoundedImageEncoding;
import com.delta.common.file.service.ThumbnailRenderer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;

@Slf4j
@Service
public class MediaLibraryService {
    private static final long MAX_INPUT = 10 * 1024 * 1024;
    private final MediaAssetRepository assets;
    private final MediaPaths paths;
    private final MediaReferenceScanner references;
    private final long targetBytes;

    MediaLibraryService(MediaAssetRepository assets, MediaPaths paths, MediaReferenceScanner references,
                        @Value("${file.upload.image-max-kib:500}") int targetKib) {
        this.assets = assets;
        this.paths = paths;
        this.references = references;
        this.targetBytes = Math.max(200L, Math.min(500L, targetKib)) * 1024;
    }

    public record Page(List<MediaAsset> records, long total, int page, int size,
                       boolean readOnly, boolean deletionEnabled, Summary summary) {}
    public record Summary(long totalCount, long totalBytes) {}
    public record Compression(MediaAsset asset, boolean changed, String reason, long freedBytes) {
        Compression(MediaAsset asset, boolean changed, String reason) { this(asset, changed, reason, 0); }
    }

    enum Sort {
        CREATED_DESC, SIZE_DESC, SIZE_ASC;
        static Sort parse(String input) {
            if (input == null) throw new BusinessException(400, "图片排序无效");
            return switch (input) {
                case "created_desc" -> CREATED_DESC;
                case "size_desc" -> SIZE_DESC;
                case "size_asc" -> SIZE_ASC;
                default -> throw new BusinessException(400, "图片排序无效");
            };
        }
    }

    @Transactional(readOnly = true, timeout = 10)
    public Page list(int page, int size, String keyword, Boolean pinned, String sort,
                     LocalDate createdFrom, LocalDate createdTo, boolean readOnly) {
        if (page < 1 || size < 1 || size > 120 || (keyword != null && keyword.length() > 200))
            throw new BusinessException(400, "分页或搜索参数无效");
        if (invalidDate(createdFrom) || invalidDate(createdTo)
                || (createdFrom != null && createdTo != null && createdFrom.isAfter(createdTo)))
            throw new BusinessException(400, "创建日期范围无效");
        var order = Sort.parse(sort);
        LocalDateTime from = createdFrom == null ? null : createdFrom.atStartOfDay();
        LocalDateTime until = createdTo == null || createdTo.equals(LocalDate.of(9999, 12, 31))
                ? null : createdTo.plusDays(1).atStartOfDay();
        var scope = paths.current();
        var summary = assets.summary(scope);
        var result = assets.list(scope, page, size, keyword, pinned, order, from, until, summary.totalCount());
        return new Page(result.records(), result.total(), page, size, readOnly, !readOnly, summary);
    }

    private static boolean invalidDate(LocalDate date) {
        return date != null && (date.getYear() < 1000 || date.getYear() > 9999);
    }

    static LocalDate parseDate(String value) {
        if (value == null) return null;
        try {
            if (value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) return LocalDate.parse(value);
        } catch (java.time.format.DateTimeParseException ignored) {
            // The wire format is strict: no coercion of invalid calendar dates.
        }
        throw new BusinessException(400, "创建日期须为有效的 YYYY-MM-DD");
    }

    MediaReferenceScanner.Result references(long id) {
        var scope = paths.current();
        return references.scan(scope, assets.require(scope, id, false));
    }

    long targetBytes() { return targetBytes; }

    MediaAsset upload(MultipartFile file, boolean pinned) {
        requireUpload(file);
        String name = safeName(file.getOriginalFilename());
        String format = format(name);
        if (format == null) throw new BusinessException(400, "仅支持 JPEG、PNG、GIF 图片");
        MediaPaths.Scope scope = paths.current();
        String publicPath = scope.newPath("jpeg".equals(format) ? "jpg" : format, LocalDate.now());
        Path input = null;
        Path output = null;
        try {
            Path target = scope.resolve(publicPath, true);
            input = Files.createTempFile(target.getParent(), ".media-input-", ".tmp");
            output = Files.createTempFile(target.getParent(), ".media-output-", ".tmp");
            var info = encodeUpload(file, format, input, output, targetBytes);
            long size = Files.size(output);
            scope.resolve(publicPath, false);
            // Publish the completed inode in a single operation without overwriting an
            // existing entry even in the event of a collision. No non-atomic fallback.
            Files.createLink(target, output);
            // If database registration fails, preserve the unannounced file. It is not
            // safe to delete a path on an ambiguous database outcome.
            return assets.insert(scope, publicPath, name, size, info.width(), info.height(), mime(format), pinned);
        } catch (IOException | UnsupportedOperationException storage) {
            throw new BusinessException(503, "媒体存储不可用或不支持原子发布");
        } finally {
            deleteTemp(output);
            deleteTemp(input);
        }
    }

    @Transactional(timeout = 20)
    public MediaAsset pin(long id, boolean pinned) {
        var scope = paths.current();
        var asset = assets.require(scope, id, true);
        assets.pin(asset, pinned);
        return assets.require(scope, id, false);
    }

    @Transactional(timeout = 20)
    public MediaAsset rename(long id, String name) {
        if (name == null || name.isBlank() || name.codePointCount(0, name.length()) > 200 || !name.equals(safeName(name)))
            throw new BusinessException(400, "显示名称无效（最多 200 字）");
        var scope = paths.current();
        var asset = assets.require(scope, id, true);
        assets.rename(asset, name);
        return assets.require(scope, id, false);
    }

    // 保留业务引用的原地址，只允许同格式替换当前租户已纳管图片；替换前重新核验原文件身份。
    @Transactional(timeout = 30)
    public MediaAsset replace(long id, MultipartFile file) {
        requireUpload(file);
        var scope = paths.current();
        var asset = assets.require(scope, id, true);
        if (!scope.managed(asset.path())) throw new BusinessException(409, "禁止替换历史图片");
        String format = format(asset.path());
        if (!format.equals(format(safeName(file.getOriginalFilename()))))
            throw new BusinessException(400, "替换图片必须与原图格式相同");
        long limit = imageLimit(scope, asset);
        Path original = resolveOriginal(scope, asset);
        Path input = null;
        Path output = null;
        try (var identity = scope.capture(original)) {
            if (identity.attributes().size() > MAX_INPUT || !format.equals(BoundedImageEncoding.inspect(identity.readPath()).format())
                    || !mime(format).equals(asset.mime()))
                throw new BusinessException(409, "原图格式或大小无法验证");
            input = Files.createTempFile(original.getParent(), ".media-input-", ".tmp");
            output = Files.createTempFile(original.getParent(), ".media-output-", ".tmp");
            var info = encodeUpload(file, format, input, output, limit);
            long size = Files.size(output);
            publishReplacement(scope, asset, identity, output);
            assets.updateContent(asset, size, info.width(), info.height());
            return assets.require(scope, id, false);
        } catch (IOException | UnsupportedOperationException error) {
            throw new BusinessException(409, "原图无法安全读取或替换");
        } finally {
            deleteTemp(output);
            deleteTemp(input);
        }
    }

    @Transactional(timeout = 30)
    public Compression compress(long id) {
        var scope = paths.current();
        return compressAtLimit(id, imageLimit(scope, assets.require(scope, id, false)));
    }

    private long imageLimit(MediaPaths.Scope scope, MediaAsset asset) {
        var refs = references.scan(scope, asset);
        if (!refs.complete()) throw new BusinessException(503, "引用扫描未完成，无法确认图片压缩上限");
        boolean poster = refs.references().stream().anyMatch(ref -> MediaReferenceScanner.posterTable(ref.table()));
        return poster ? BoundedImageEncoding.POSTER_LIMIT : targetBytes;
    }

    @Transactional(timeout = 30)
    public Compression compressAtLimit(long id, long limit) {
        var scope = paths.current();
        var asset = assets.require(scope, id, true); // tenant-routed InnoDB lock, held through replacement
        Path original = resolveOriginal(scope, asset);
        Path output = null;
        try (var identity = scope.capture(original)) {
            BasicFileAttributes old = identity.attributes();
            if (old.size() > MAX_INPUT) return new Compression(asset, false, "INPUT_TOO_LARGE");
            var info = BoundedImageEncoding.inspect(identity.readPath());
            String format = format(asset.path());
            if (!info.format().equals(format) || !asset.mime().equals(mime(format)))
                throw new BusinessException(409, "原图格式和登记信息不符");
            if (info.animated() || "gif".equals(format) || ("png".equals(format) && hasPngAnimation(identity.readPath())))
                return new Compression(asset, false, "ANIMATED_OR_GIF");
            if (old.size() <= limit) {
                if (!identity.unchanged()) throw new BusinessException(409, "原图已变化，请刷新后重试");
                assets.updateEncoding(asset, old.size(), info.width(), info.height());
                return new Compression(assets.require(scope, id, false), false, "WITHIN_LIMIT");
            }
            output = Files.createTempFile(original.getParent(), ".media-output-", ".tmp");
            try (var input = Files.newInputStream(identity.readPath(), LinkOption.NOFOLLOW_LINKS)) {
                if (!BoundedImageEncoding.encode(input, format, output, limit))
                    return new Compression(asset, false, "TARGET_UNREACHABLE");
            }
            var encoded = BoundedImageEncoding.validate(output);
            long size = Files.size(output);
            if (!format.equals(encoded.format()) || encoded.animated() || size >= old.size())
                return new Compression(asset, false, "NO_SAFE_REDUCTION");
            publishReplacement(scope, asset, identity, output);
            // A DB failure after the rename can leave stale metadata, but never deletes
            // the canonical URL. Retrying repairs metadata from the current file.
            assets.updateContent(asset, size, encoded.width(), encoded.height());
            return new Compression(assets.require(scope, id, false), true, "COMPRESSED", old.size() - size);
        } catch (AtomicMoveNotSupportedException error) {
            throw new BusinessException(409, "存储不支持原子替换，原图未改动");
        } catch (IOException | UnsupportedOperationException error) {
            throw new BusinessException(409, "原图无法安全读取或替换");
        } finally {
            deleteTemp(output);
        }
    }

    private BoundedImageEncoding.Info encodeUpload(MultipartFile file, String format, Path input, Path output, long limit)
            throws IOException {
        try (var contents = file.getInputStream()) {
            byte[] bytes = contents.readNBytes((int) MAX_INPUT + 1);
            if (bytes.length == 0 || bytes.length > MAX_INPUT)
                throw new BusinessException(400, "请选择 10 MiB 以内的图片");
            Files.write(input, bytes);
        }
        try {
            var info = BoundedImageEncoding.inspect(input);
            if (!format.equals(info.format())) throw new BusinessException(400, "图片内容与扩展名不符");
            if ("png".equals(format) && hasPngAnimation(input))
                throw new BusinessException(400, "媒体库暂不支持 APNG 上传");
            try (var bytes = Files.newInputStream(input, LinkOption.NOFOLLOW_LINKS)) {
                if (!BoundedImageEncoding.encode(bytes, format, output, limit))
                    throw new BusinessException(422, "图片无法在保留原格式的前提下满足体积上限");
            }
            var encoded = BoundedImageEncoding.inspect(output);
            if (!format.equals(encoded.format())) throw new IOException("Incorrect encoded format");
            return encoded;
        } catch (IOException invalid) {
            throw new BusinessException(400, "图片内容无效或超出解码限制");
        }
    }

    private static void requireUpload(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > MAX_INPUT)
            throw new BusinessException(400, "请选择 10 MiB 以内的图片");
    }

    private static Path resolveOriginal(MediaPaths.Scope scope, MediaAsset asset) {
        try { return scope.resolve(asset.path(), false); }
        catch (IOException error) { throw new BusinessException(409, "原图无法安全读取"); }
    }

    private static void publishReplacement(MediaPaths.Scope scope, MediaAsset asset,
                                           MediaPaths.FileIdentity identity, Path output) throws IOException {
        if (!identity.unchanged())
            throw new BusinessException(409, "原图已变化，请刷新后重试");
        var old = identity.attributes();
        // Distinct whole-second mtime also protects Last-Modified based revalidation.
        var mtime = java.time.Instant.ofEpochSecond(Math.max(java.time.Instant.now().getEpochSecond(),
                old.lastModifiedTime().toInstant().getEpochSecond() + 1));
        Files.setLastModifiedTime(output, FileTime.from(mtime));
        Files.move(output, identity.original(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        invalidate(scope, asset, old);
    }

    static void invalidate(MediaPaths.Scope scope, MediaAsset asset, BasicFileAttributes old) {
        try {
            Path cache = scope.cache();
            if (cache != null) ThumbnailRenderer.invalidate(cache, scope.thumbnailIdentity(asset.path()), old);
        } catch (IOException | RuntimeException error) {
            // Old entries have a different cache key. Scheduled derivative cleanup is the fallback.
            log.warn("旧缩略图未能立即清理: assetId={}, errorType={}", asset.id(), error.getClass().getSimpleName());
        }
    }

    static String format(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "jpeg";
        if (lower.endsWith(".png")) return "png";
        if (lower.endsWith(".gif")) return "gif";
        return null;
    }

    static String mime(String format) { return "image/" + format; }

    static String safeName(String candidate) {
        if (candidate == null) return "";
        String name = candidate.substring(Math.max(candidate.lastIndexOf('/'), candidate.lastIndexOf('\\')) + 1)
                .replaceAll("[\\p{Cc}\\p{Cf}]", "").strip();
        if (name.codePointCount(0, name.length()) <= 200) return name;
        int dot = name.lastIndexOf('.');
        String extension = dot >= 0 && name.length() - dot <= 5 ? name.substring(dot) : "";
        return name.substring(0, name.offsetByCodePoints(0, 200 - extension.length())) + extension;
    }

    private static boolean hasPngAnimation(Path file) throws IOException {
        // PNG animation control must precede the first IDAT. Don't decode control/auxiliary chunks.
        try (var in = new java.io.DataInputStream(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS))) {
            if (in.readLong() != 0x89504e470d0a1a0aL) throw new IOException("Invalid PNG signature");
            for (int i = 0; i < 4096; i++) {
                long size = Integer.toUnsignedLong(in.readInt());
                int chunk = in.readInt();
                if (chunk == 0x6163544c) return true; // acTL
                if (chunk == 0x49444154) return false; // IDAT
                in.skipNBytes(size + 4);
            }
            throw new IOException("PNG chunk limit");
        }
    }

    private static void deleteTemp(Path file) {
        if (file == null) return;
        try { Files.deleteIfExists(file); }
        catch (IOException error) { log.warn("媒体临时文件清理失败: {}", error.getClass().getSimpleName()); }
    }
}
