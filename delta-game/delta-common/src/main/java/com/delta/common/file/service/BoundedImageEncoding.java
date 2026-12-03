package com.delta.common.file.service;

import com.delta.common.exception.BusinessException;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.concurrent.Semaphore;

/** Bounds decode work, never flattens animated GIFs, and emits the requested file format. */
public final class BoundedImageEncoding {
    public static final long NORMAL_LIMIT = 500L * 1024;
    public static final long POSTER_LIMIT = 2L * 1024 * 1024;
    private static final int MAX_INPUT = 10 * 1024 * 1024;
    private static final int MAX_PIXELS = 16_000_000;
    private static final long MAX_GIF_PIXELS = 32_000_000L;
    private static final Semaphore SLOTS = new Semaphore(2, true);
    private static final float[] JPEG_QUALITY = {0.86f, 0.78f, 0.69f};

    private BoundedImageEncoding() {}

    public record Info(int width, int height, String format, boolean animated) {}

    public static Info inspect(Path path) throws IOException {
        return inspect(path, false);
    }

    public static Info validate(Path path) throws IOException {
        return inspect(path, true);
    }

    /** Metadata-only inventory; unlike decoding, does not load large legacy files into memory. */
    public static Info header(Path path) throws IOException {
        acquire();
        try (var image = new javax.imageio.stream.FileImageInputStream(path.toFile())) {
            var readers = ImageIO.getImageReaders(image);
            if (!readers.hasNext()) throw new IOException("unsupported or invalid image");
            var reader = readers.next();
            try {
                reader.setInput(image, true, true);
                String type;
                try { type = format(reader.getFormatName()); }
                catch (IllegalArgumentException bad) { throw new IOException("unsupported raster type"); }
                int w = reader.getWidth(0), h = reader.getHeight(0);
                if (w < 1 || h < 1) throw new IOException("invalid dimensions");
                return new Info(w, h, type, false);
            } finally { reader.dispose(); }
        } finally { SLOTS.release(); }
    }

    private static Info inspect(Path path, boolean decode) throws IOException {
        acquire();
        try (var in = Files.newInputStream(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            return read(in, decode).info();
        } finally { SLOTS.release(); }
    }

    public static boolean encode(InputStream in, String format, Path output, long maxBytes) throws IOException {
        return encodeImage(in, format, output, maxBytes, false) != null;
    }

    /** General upload returns the selected suffix; opaque PNGs can use JPEG, but existing URLs cannot. */
    public static String encodeUpload(InputStream in, String extension, Path output, long maxBytes) throws IOException {
        return encodeImage(in, extension, output, maxBytes, true);
    }

    private record Decoded(Info info, BufferedImage image, byte[] source) {}

    private static String format(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "jpg", "jpeg" -> "jpeg";
            case "png" -> "png";
            case "gif" -> "gif";
            default -> throw new IllegalArgumentException("unsupported raster type");
        };
    }

    private static Decoded read(InputStream in, boolean decode) throws IOException {
        byte[] bytes = in.readNBytes(MAX_INPUT + 1);
        if (bytes.length == 0 || bytes.length > MAX_INPUT) throw new IOException("image input limit");
        try (var image = new javax.imageio.stream.MemoryCacheImageInputStream(new java.io.ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(image);
            if (!readers.hasNext()) throw new IOException("unsupported or invalid image");
            ImageReader reader = readers.next();
            try {
                reader.setInput(image, false, true);
                String fmt;
                try { fmt = format(reader.getFormatName()); }
                catch (IllegalArgumentException bad) { throw new IOException("unsupported raster type"); }
                int width = reader.getWidth(0), height = reader.getHeight(0);
                pixels(width, height);
                boolean animated = false;
                if ("gif".equals(fmt)) {
                    int count = reader.getNumImages(true);
                    if (count < 1 || count > 200) throw new IOException("GIF frame limit");
                    long total = 0;
                    for (int i = 0; i < count; i++) {
                        total += pixels(reader.getWidth(i), reader.getHeight(i));
                        if (total > MAX_GIF_PIXELS) throw new IOException("GIF decoded pixel limit");
                        if (decode && reader.read(i) == null) throw new IOException("invalid GIF frame");
                    }
                    animated = count > 1;
                }
                return new Decoded(new Info(width,height,fmt,animated),
                        decode && !"gif".equals(fmt) ? reader.read(0) : null, bytes);
            } finally { reader.dispose(); }
        }
    }

    private static void acquire() {
        if (!SLOTS.tryAcquire()) throw new BusinessException(429, "图片处理繁忙，请稍后重试");
    }

    private static long pixels(int w, int h) throws IOException {
        long pixels = (long) w * h;
        if (w < 1 || h < 1 || pixels > MAX_PIXELS) throw new IOException("decoded pixel limit");
        return pixels;
    }

    private static String encodeImage(InputStream in, String claimed, Path output, long maxBytes, boolean select) throws IOException {
        if (maxBytes < 200L * 1024 || maxBytes > POSTER_LIMIT) throw new IllegalArgumentException("image byte limit");
        acquire();
        try {
            Decoded decoded = read(in, true);
            String requested = format(claimed);
            if (select && !requested.equals(decoded.info().format())) throw new IOException("file signature differs from extension");
            if ("gif".equals(requested) || "gif".equals(decoded.info().format())) {
                if (!"gif".equals(requested) || !"gif".equals(decoded.info().format()) || decoded.source().length > maxBytes) return null;
                Files.write(output, decoded.source(), StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
                return "gif";
            }
            BufferedImage image = decoded.image();
            boolean hasAlpha = ImageEncoding.hasTransparency(image);
            if (select) requested = hasAlpha ? "png" : "jpeg";
            if ("jpeg".equals(requested) && hasAlpha) return null;
            boolean png = "png".equals(requested);
            boolean poster = maxBytes == POSTER_LIMIT;
            int maxHeight = poster ? Integer.MAX_VALUE : 1920;
            int lastWidth = -1, lastHeight = -1;
            for (int side : new int[]{1920, 1600, 1360, 1120, 960, 800, 640, 512, 384, 320, 256, 192, 128}) {
                var sized = ImageEncoding.resize(image, side, poster ? maxHeight : side);
                if (sized.getWidth() == lastWidth && sized.getHeight() == lastHeight) continue;
                lastWidth = sized.getWidth();
                lastHeight = sized.getHeight();
                for (float quality : png ? new float[]{1f} : JPEG_QUALITY) {
                    Files.newByteChannel(output, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE).close();
                    ImageEncoding.write(sized, output, png, quality);
                    if (Files.size(output) <= maxBytes) return png ? "png" : "jpg";
                }
            }
            return null;
        } finally { SLOTS.release(); }
    }
}
