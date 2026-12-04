package com.delta.common.file.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.IIOException;
import javax.imageio.ImageIO;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static com.delta.common.file.service.ThumbnailAccept.Format;

/** Negotiates derivatives of an already authorized, immutable public upload. */
public final class ThumbnailRenderer {
    public record Representation(Path path, MediaType type, String etag) {}
    private record Traits(Format originalOnly, boolean transparent) {
        boolean allows(Format format) {
            if (originalOnly != null) return format == originalOnly;
            return format != Format.GIF && !(transparent && format == Format.JPEG);
        }
    }
    private record Decoded(Traits traits, BufferedImage pixels) {}
    private record Variant(Format format, Representation resource, boolean original) {
        boolean ready() {
            return original || Files.isRegularFile(resource.path(), LinkOption.NOFOLLOW_LINKS);
        }
        boolean available() {
            return format != Format.WEBP || ready() || WebpEncoder.available();
        }
    }

    private final Semaphore workers = new Semaphore(2);
    // Only validated traits, never pixels or Accept strings. Disk derivatives outlive this hint.
    private final Cache<String, Traits> traits = Caffeine.newBuilder().maximumSize(4096).build();

    /** 按浏览器接受的格式协商；透明像素不转 JPEG，GIF 和识别出的 APNG 保留原件。 */
    public Representation render(Path source, Path cache, String identity, int width, List<String> accept)
            throws IOException, InterruptedException {
        var preferences = ThumbnailAccept.inPreferenceOrder(accept);
        if (preferences.isEmpty()) return null;
        var attrs = Files.readAttributes(source, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        String key = cacheKey(identity, width, attrs);
        Traits known = traits.getIfPresent(key);
        if (known != null) {
            var preferred = variants(preferences, known, key, source, cache).findFirst();
            if (preferred.isEmpty()) return null;
            if (preferred.get().ready()) return preferred.get().resource();
        } else if (preferences.get(0) != Format.GIF) {
            // After restart/eviction the first-choice derivative itself proves eligibility.
            // Never serve a lower-ranked cache entry merely because it already exists.
            var first = variant(preferences.get(0), key, source, cache, false);
            if (first.ready()) return first.resource();
        }

        if (!workers.tryAcquire(10, TimeUnit.SECONDS))
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        try {
            var decoded = decode(source, width);
            traits.put(key, decoded.traits);
            var choices = variants(preferences, decoded.traits, key, source, cache).iterator();
            while (choices.hasNext()) {
                var variant = choices.next();
                if (variant.ready()) return variant.resource;
                Files.createDirectories(cache);
                if (!cache.toRealPath().equals(cache)) throw notFound();
                Path temp = Files.createTempFile(cache, "encoding-", ".tmp");
                try {
                    if (variant.format == Format.WEBP) {
                        if (!WebpEncoder.write(decoded.pixels, temp)) continue;
                    } else {
                        ImageEncoding.write(decoded.pixels, temp, variant.format == Format.PNG);
                    }
                    Files.move(temp, variant.resource.path(), StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE);
                    return variant.resource;
                } finally {
                    Files.deleteIfExists(temp);
                }
            }
            return null;
        } finally {
            workers.release();
        }
    }

    private static Stream<Variant> variants(List<Format> preferences, Traits traits,
                                            String key, Path source, Path cache) {
        boolean original = traits.originalOnly != null;
        return preferences.stream().filter(traits::allows)
                .map(format -> variant(format, key, source, cache, original)).filter(Variant::available);
    }

    /** Invalidate only derivatives of the old inode/version in this tenant cache. */
    public static void invalidate(Path cache, String identity, BasicFileAttributes old) throws IOException {
        if (!Files.exists(cache, LinkOption.NOFOLLOW_LINKS)) return;
        if (!Files.isDirectory(cache, LinkOption.NOFOLLOW_LINKS) || !cache.toRealPath().equals(cache))
            throw new IOException("unsafe thumbnail cache directory");
        for (int width : new int[]{160, 320, 640, 1080}) {
            String key = cacheKey(identity, width, old);
            for (Format format : Format.values()) {
                if (format != Format.GIF)
                    Files.deleteIfExists(cache.resolve(hash(key + ":scaled:" + format.extension) + "." + format.extension));
            }
        }
    }

    private static String cacheKey(String identity, int width, BasicFileAttributes attrs) {
        return "thumbnail-v2:" + identity + ":" + width + ":" + attrs.size() + ":" + attrs.lastModifiedTime();
    }

    private static Variant variant(Format format, String key, Path source, Path cache, boolean original) {
        String digest = hash(key + ":" + (original ? "original:" : "scaled:") + format.extension);
        var path = original ? source : cache.resolve(digest + "." + format.extension);
        // Upload metadata identifies equivalent content, not byte identity across codec updates.
        return new Variant(format, new Representation(path, format.type, "W/\"" + digest + "\""), original);
    }

    private static Decoded decode(Path source, int width) throws IOException {
        String name = source.getFileName().toString().toLowerCase(Locale.ROOT);
        try (var input = ImageIO.createImageInputStream(source.toFile())) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw notFound();
            var reader = readers.next();
            try {
                String type = reader.getFormatName().toLowerCase(Locale.ROOT);
                Format original = null;
                if (name.endsWith(".gif") && type.equals("gif")) original = Format.GIF;
                else if (name.endsWith(".png") && type.equals("png")) {
                    if (animatedPng(input)) original = Format.PNG;
                } else if (!(type.equals("jpeg") && (name.endsWith(".jpg") || name.endsWith(".jpeg"))))
                    throw notFound();
                reader.setInput(input, true, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                if (w < 1 || h < 1 || (long) w * h > 16_000_000L)
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
                BufferedImage first = reader.read(0);
                if (original != null) return new Decoded(new Traits(original, false), null);
                var resized = ImageEncoding.resize(first, width, width * 4);
                return new Decoded(new Traits(null, ImageEncoding.hasTransparency(resized)), resized);
            } finally {
                reader.dispose();
            }
        } catch (IIOException | java.io.EOFException invalid) {
            throw notFound();
        }
    }

    /** APNG's acTL precedes the first IDAT. Skip payloads without inflating ancillary metadata. */
    private static boolean animatedPng(ImageInputStream input) throws IOException {
        long length = input.length();
        input.mark();
        try {
            input.seek(8); // the PNG ImageReader already checked the signature
            for (int chunks = 0; chunks < 4096; chunks++) {
                long size = input.readUnsignedInt();
                int tag = input.readInt();
                long next = input.getStreamPosition() + size + 4; // includes CRC
                if (next > length) throw notFound();
                if (tag == 0x49444154) return false; // IDAT
                if (tag == 0x6163544c) { // acTL
                    if (size != 8) throw notFound();
                    return true;
                }
                input.seek(next);
            }
            throw notFound();
        } finally {
            input.reset();
        }
    }

    private static String hash(String key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static ResponseStatusException notFound() { return new ResponseStatusException(HttpStatus.NOT_FOUND); }
}
