package com.delta.player.service;

import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Optional;
import java.util.regex.Pattern;

/** Reads the already-recorded upload, never a URL or path supplied by the preview client. */
@Service
public class WithdrawProofReader {
    private static final int MAX = 10 * 1024 * 1024;
    private static final Pattern UPLOAD = Pattern.compile(
            "\\d{4}/\\d{2}/\\d{2}/[a-fA-F0-9-]{32,36}\\.(?i:png|jpe?g|gif)");
    private final Path base;
    private final TenantProperties tenants;

    public WithdrawProofReader(@Value("${file.upload.path:/data/upload}") String path, TenantProperties tenants) {
        this.base = Path.of(path);
        this.tenants = tenants;
    }

    public record Picture(MediaType type, byte[] bytes) {}

    public Optional<Picture> open(String reference, String requestHost) {
        String publicPath = localPath(reference, requestHost);
        if (publicPath == null) return Optional.empty();
        String name = publicPath.substring("/file/".length());
        try {
            Path root = base.toRealPath();
            if (tenants.isEnabled()) {
                final String tenant = TenantContext.currentIdOrNull();
                if (tenant == null) return Optional.empty();
                root = root.resolve(tenant);
                if (!root.equals(root.toRealPath())) return Optional.empty();
                if (name.startsWith(tenant + "/")) name = name.substring(tenant.length() + 1);
            }
            if (!UPLOAD.matcher(name).matches()) return Optional.empty();
            Path file = root.resolve(name);
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !file.equals(file.toRealPath()))
                return Optional.empty();
            try (var bytes = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                byte[] body = bytes.readNBytes(MAX + 1);
                if (body.length == 0 || body.length > MAX) return Optional.empty();
                MediaType type = rasterType(body);
                return type == null || !boundedDimensions(body) ? Optional.empty() : Optional.of(new Picture(type, body));
            }
        } catch (IOException | IllegalArgumentException error) {
            return Optional.empty();
        }
    }

    private static String localPath(String reference, String requestHost) {
        if (reference == null || reference.length() > 512) return null;
        String value = reference.trim();
        if (value.startsWith("/file/")) return value;
        try {
            URI uri = URI.create(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || !uri.getHost().equalsIgnoreCase(requestHost) || (uri.getPort() != -1 && uri.getPort() != 443)
                    || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null)
                return null;
            String path = uri.getRawPath();
            return path != null && path.startsWith("/file/") ? path : null;
        } catch (IllegalArgumentException error) {
            return null;
        }
    }

    private static boolean boundedDimensions(byte[] bytes) throws IOException {
        // Limit raster dimensions without ever expanding a legacy image in the API JVM.
        try (var stream = new javax.imageio.stream.MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) return false;
            var reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                return width > 0 && height > 0 && (long) width * height <= 16_000_000;
            } finally {
                reader.dispose();
            }
        }
    }

    private static MediaType rasterType(byte[] bytes) {
        if (bytes.length >= 24 && Arrays.equals(bytes, 0, 8,
                new byte[]{(byte)137, 80, 78, 71, 13, 10, 26, 10}, 0, 8)) return MediaType.IMAGE_PNG;
        if (bytes.length >= 12 && (bytes[0] & 255) == 255 && (bytes[1] & 255) == 216 && (bytes[2] & 255) == 255)
            return MediaType.IMAGE_JPEG;
        if (bytes.length >= 14 && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F'
                && bytes[3] == '8' && (bytes[4] == '7' || bytes[4] == '9') && bytes[5] == 'a') return MediaType.IMAGE_GIF;
        return null;
    }
}
