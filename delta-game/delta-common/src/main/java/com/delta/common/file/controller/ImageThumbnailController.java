package com.delta.common.file.controller;

import com.delta.common.file.service.ThumbnailRenderer;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantIds;
import com.delta.common.tenant.TenantProperties;
import com.delta.common.tenant.TenantRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Set;
import java.util.regex.Pattern;

/** Derivatives of already-public upload images. Never fetch remote URLs or arbitrary paths. */
@RestController
public class ImageThumbnailController {
    private static final Set<Integer> WIDTHS = Set.of(160, 320, 640, 1080);
    private static final Pattern PUBLIC_IMAGE = Pattern.compile("\\d{4}/\\d{2}/\\d{2}/[a-fA-F0-9-]{32,36}\\.(?i:png|jpg|jpeg|gif)");
    private static final CacheControl PUBLIC_CACHE = CacheControl.maxAge(Duration.ofDays(365)).cachePublic()
            .immutable().staleWhileRevalidate(Duration.ofDays(7));

    @Value("${file.upload.path:/data/upload}")
    private String uploadPath;
    @Autowired(required = false) private TenantProperties tenantProperties;
    @Autowired(required = false) private TenantRegistry tenantRegistry;
    private final ThumbnailRenderer renderer = new ThumbnailRenderer();

    @GetMapping("/file/thumbnail/{width}/{year}/{month}/{day}/{filename:.+}")
    public ResponseEntity<FileSystemResource> thumbnail(@PathVariable int width, @PathVariable String year,
            @PathVariable String month, @PathVariable String day, @PathVariable String filename,
            @RequestHeader HttpHeaders headers) throws Exception {
        String tenant = sharedMode() ? requireActiveTenant(TenantContext.currentIdOrNull()) : null;
        return thumbnailFor(tenant, width, year, month, day, filename, headers);
    }

    @GetMapping("/file/thumbnail/{width}/{tenant}/{year}/{month}/{day}/{filename:.+}")
    public ResponseEntity<FileSystemResource> tenantThumbnail(@PathVariable int width, @PathVariable String tenant,
            @PathVariable String year, @PathVariable String month, @PathVariable String day, @PathVariable String filename,
            @RequestHeader HttpHeaders headers) throws Exception {
        if (!sharedMode() || !TenantIds.requireContext(tenant).equals(TenantContext.currentIdOrNull())) throw notFound();
        return thumbnailFor(requireActiveTenant(tenant), width, year, month, day, filename, headers);
    }

    private ResponseEntity<FileSystemResource> thumbnailFor(String tenant, int width, String year, String month,
            String day, String filename, HttpHeaders headers) throws Exception {
        String relative = year + "/" + month + "/" + day + "/" + filename;
        if (!WIDTHS.contains(width) || !PUBLIC_IMAGE.matcher(relative).matches()) throw notFound();
        Path uploads = Path.of(uploadPath);
        if (!Files.isDirectory(uploads)) throw notFound();
        Path root = uploads.toRealPath();
        if (tenant != null) root = root.resolve(tenant);
        Path source = root.resolve(relative);
        if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS) || !source.toRealPath().equals(source)) throw notFound();
        Path cache = root.resolve(".thumbnails");
        if (Files.exists(cache, LinkOption.NOFOLLOW_LINKS) &&
                (!Files.isDirectory(cache, LinkOption.NOFOLLOW_LINKS) || !cache.toRealPath().equals(cache))) throw notFound();

        var result = renderer.render(source, cache, (tenant == null ? "" : tenant) + "/" + relative, width,
                headers.get(HttpHeaders.ACCEPT));
        if (result == null) return ResponseEntity.status(HttpStatus.NOT_ACCEPTABLE).varyBy(HttpHeaders.ACCEPT)
                .cacheControl(CacheControl.noStore()).build();
        // Spring MVC evaluates If-None-Match after this representation and its Vary header are selected.
        return ResponseEntity.ok().cacheControl(PUBLIC_CACHE).varyBy(HttpHeaders.ACCEPT).eTag(result.etag())
                .contentType(result.type()).header("X-Content-Type-Options", "nosniff")
                .body(new FileSystemResource(result.path()));
    }

    private boolean sharedMode() { return tenantProperties != null && tenantProperties.isEnabled(); }

    private String requireActiveTenant(String id) {
        if (id == null || tenantRegistry == null || tenantRegistry.findById(id).filter(t -> t.active()).isEmpty())
            throw notFound();
        return id;
    }

    private static ResponseStatusException notFound() { return new ResponseStatusException(HttpStatus.NOT_FOUND); }
}
