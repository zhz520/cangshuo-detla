package com.delta.admin.media;

import com.delta.common.exception.BusinessException;
import com.delta.common.file.service.ManagedMediaName;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Set;
import java.util.HashSet;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/** Only new library-owned raster images in the current tenant are eligible for replacement. */
@Component
class MediaPaths {
    private static final String PUBLIC_PREFIX = "/file/";
    private static final Pattern RELATIVE = Pattern.compile(
            "[0-9]{4}/[0-9]{2}/[0-9]{2}/" + ManagedMediaName.PATTERN);
    private static final String RELATIVE_IMAGE =
            "[0-9]{4}/[0-9]{2}/[0-9]{2}/[a-fA-F0-9-]{32,36}\\.([jJ][pP][eE]?[gG]|[pP][nN][gG]|[gG][iI][fF])";
    private static final Pattern IMAGE = Pattern.compile(RELATIVE_IMAGE);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu/MM/dd");
    private static final LinkOption NOFOLLOW = LinkOption.NOFOLLOW_LINKS;
    private static final Set<String> RESERVED = Set.of("wxpay", "private");
    private final Path base;
    private final TenantRegistry tenants;
    private final Set<String> localHosts;

    MediaPaths(@Value("${file.upload.path:/data/upload}") String base, TenantRegistry tenants,
               @Value("${file.upload.url-prefix:/file/}") String configuredUrl,
               @Value("${file.media.legacy-hosts:}") String configuredHosts) {
        this.base = Path.of(base).toAbsolutePath().normalize();
        this.tenants = tenants;
        Set<String> hosts = new HashSet<>();
        String host = urlHost(configuredUrl);
        if (host != null) hosts.add(host);
        for (String allowed : configuredHosts.split(",")) {
            if (!allowed.isBlank()) hosts.add(allowed.strip().toLowerCase(Locale.ROOT));
        }
        this.localHosts = Set.copyOf(hosts);
    }

    Scope current() {
        if (!tenants.isSharedEnabled()) return new Scope(base, null, localHosts);
        String tenant = TenantContext.requireId();
        if (RESERVED.contains(tenant))
            throw new BusinessException(503, "媒体库租户不可用");
        var current = tenants.findById(tenant).filter(t -> t.active())
                .orElseThrow(() -> new BusinessException(503, "媒体库租户不可用"));
        return new Scope(base.resolve(tenant), tenant, Set.copyOf(current.hosts()));
    }

    record Scope(Path root, String tenant, Set<String> hosts) {
        String prefix() { return PUBLIC_PREFIX + (tenant == null ? "" : tenant + "/"); }

        String newPath(String extension, LocalDate date) {
            return prefix() + DATE.format(date) + "/" + ManagedMediaName.create(extension);
        }

        boolean owns(String path) {
            return path != null && path.startsWith(prefix()) &&
                    IMAGE.matcher(path.substring(prefix().length())).matches();
        }

        boolean managed(String path) { return owns(path) && RELATIVE.matcher(relative(path)).matches(); }
        String sqlPattern() { return "^" + prefix() + RELATIVE_IMAGE + "$"; }

        boolean datedDirectory(Path directory) {
            if (root.equals(directory)) return true;
            if (!directory.startsWith(root)) return false;
            return root.relativize(directory).toString().replace('\\', '/')
                    .matches("[0-9]{4}(?:/(?:0[1-9]|1[0-2])(?:/(?:0[1-9]|[12][0-9]|3[01]))?)?");
        }

        String diskPath(Path file) {
            if (!file.startsWith(root) || !datedDirectory(file.getParent())) return null;
            String canonical = prefix() + root.relativize(file).toString().replace('\\', '/');
            return owns(canonical) ? canonical : null;
        }

        boolean acceptsHost(String url) {
            String host = urlHost(url);
            return host != null && hosts.contains(host);
        }

        String legacyCanonical(String path) {
            if (owns(path)) return path;
            if (tenant != null && path.startsWith(PUBLIC_PREFIX)
                    && IMAGE.matcher(path.substring(PUBLIC_PREFIX.length())).matches())
                return prefix() + path.substring(PUBLIC_PREFIX.length());
            return null;
        }

        String relative(String publicPath) {
            if (!owns(publicPath)) throw new BusinessException(404, "媒体不存在");
            return publicPath.substring(prefix().length());
        }

        Path resolve(String publicPath, boolean createParents) throws IOException {
            Path target = root.resolve(relative(publicPath));
            checkDirectories(target.getParent(), createParents);
            return target;
        }

        Path cache() throws IOException {
            Path dir = root.resolve(".thumbnails");
            if (Files.notExists(dir, NOFOLLOW)) return null;
            checkDirectories(dir, false);
            return dir;
        }

        String thumbnailIdentity(String path) { return (tenant == null ? "" : tenant) + "/" + relative(path); }

        BasicFileAttributes currentFile(Path path) throws IOException {
            checkDirectories(path.getParent(), false);
            var attrs = Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW);
            if (!attrs.isRegularFile() || !path.equals(path.toRealPath()))
                throw new IOException("Invalid media file");
            return attrs;
        }

        FileIdentity capture(Path path) throws IOException {
            var before = currentFile(path);
            if (before.fileKey() != null) return new FileIdentity(this, path, before, null);
            if (path.getFileSystem() != FileSystems.getDefault() || !"\\".equals(path.getFileSystem().getSeparator())
                    || !"NTFS".equalsIgnoreCase(Files.getFileStore(path.getParent()).type()))
                throw new IOException("Filesystem did not supply a file identity");

            // Windows NIO can report no fileKey. Hold the original NTFS object
            // via a unique same-directory hard link and ask the provider whether
            // the canonical entry still resolves to that distinct name's object.
            Path witness = path.resolveSibling(".media-identity-" + UUID.randomUUID() + ".tmp");
            Files.createLink(witness, path);
            var identity = new FileIdentity(this, path, before, witness);
            try {
                if (!identity.unchanged()) throw new IOException("Media changed before identity capture");
                return identity;
            } catch (IOException | RuntimeException error) {
                try { identity.close(); }
                catch (IOException cleanup) { error.addSuppressed(cleanup); }
                throw error;
            }
        }
    }

    record FileIdentity(Scope scope, Path original, BasicFileAttributes attributes, Path witness) implements AutoCloseable {
        Path readPath() { return witness == null ? original : witness; }

        boolean unchanged() throws IOException {
            var latest = scope.currentFile(original);
            if (attributes.size() != latest.size() || !attributes.lastModifiedTime().equals(latest.lastModifiedTime()))
                return false;
            if (witness == null) return attributes.fileKey().equals(latest.fileKey());
            var alias = scope.currentFile(witness);
            return latest.size() == alias.size() && latest.lastModifiedTime().equals(alias.lastModifiedTime())
                    && Files.isSameFile(original, witness);
        }

        @Override
        public void close() throws IOException {
            if (witness != null) {
                checkDirectories(witness.getParent(), false);
                Files.deleteIfExists(witness);
            }
        }
    }

    private static String urlHost(String value) {
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            return uri.getRawUserInfo() == null && host != null ? host.toLowerCase(Locale.ROOT) : null;
        } catch (IllegalArgumentException error) {
            return null;
        }
    }

    private static void checkDirectories(Path directory, boolean create) throws IOException {
        Path cursor = directory.getRoot();
        for (Path part : directory) {
            cursor = cursor.resolve(part);
            if (create && Files.notExists(cursor, NOFOLLOW)) {
                try { Files.createDirectory(cursor); }
                catch (FileAlreadyExistsException raced) { /* validate the winning entry below */ }
            }
            if (!Files.isDirectory(cursor, NOFOLLOW) || !cursor.equals(cursor.toRealPath()))
                throw new IOException("Invalid media directory");
        }
    }
}
