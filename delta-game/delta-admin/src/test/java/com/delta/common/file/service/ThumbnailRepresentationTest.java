package com.delta.common.file.service;

import com.delta.common.file.controller.ImageThumbnailController;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantProperties;
import com.delta.common.tenant.TenantRegistry;
import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.withSettings;
import static org.mockito.MockMakers.INLINE;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ThumbnailRepresentationTest {
    private static final String DATE = "2026/11/01/";
    private static final String NAME = "a".repeat(32) + ".png";
    private static final String ROUTE = "/file/thumbnail/160/";
    private static final String URL = ROUTE + DATE + NAME;
    @TempDir Path root;
    private ImageThumbnailController controller;
    private MockMvc mvc;

    @BeforeEach void setup() {
        controller = new ImageThumbnailController();
        ReflectionTestUtils.setField(controller, "uploadPath", root.toString());
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test void actualWebpAndJpegHaveIndependentCacheEntriesAndValidators() throws Exception {
        Path source = png(root, false);
        byte[] original = Files.readAllBytes(source);
        var jpeg = request(URL, null, null);
        var webp = request(URL, "image/avif,image/webp,image/*;q=0.8", jpeg.getHeader("ETag"));
        assertThat(jpeg.getContentType()).isEqualTo("image/jpeg");
        assertThat(ImageIO.read(new ByteArrayInputStream(jpeg.getContentAsByteArray())).getWidth()).isEqualTo(160);
        assertThat(webp.getStatus()).isEqualTo(200);
        assertThat(webp.getContentType()).isEqualTo("image/webp");
        byte[] rgba = decodeWebp(webp.getContentAsByteArray(), 160, 80);
        assertThat(rgba[3] & 255).isEqualTo(255);
        assertThat(rgba[0] & 255).isBetween(147, 173); // source red = 160; lossy RGB
        String jpgTag = jpeg.getHeader("ETag"), webpTag = webp.getHeader("ETag");
        assertThat(webpTag).isNotBlank().isNotEqualTo(jpgTag);
        assertThat(webp.getHeader("Vary")).contains("Accept");
        // 图片可以保留原 URL 替换，浏览器须重校验，不能长期当作不可变资源。
        assertThat(webp.getHeader("Cache-Control")).contains("public", "no-cache", "must-revalidate")
                .doesNotContain("immutable");
        assertThat(webp.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        mvc.perform(get(URL).header("Accept", "image/webp").header("If-None-Match", "\"other\", " + webpTag))
                .andExpect(status().isNotModified()).andExpect(content().bytes(new byte[0]))
                .andExpect(header().string("ETag", webpTag)).andExpect(header().string("Vary", "Accept"));
        var jpegAgain = request(URL, "image/webp;q=0,image/*", webpTag);
        assertThat(jpegAgain.getStatus()).isEqualTo(200);
        assertThat(jpegAgain.getHeader("ETag")).isEqualTo(jpgTag);
        assertThat(jpegAgain.getContentAsByteArray()).isEqualTo(jpeg.getContentAsByteArray());
        assertThat(request(URL, "image/webp;q=0.9", null).getContentAsByteArray()).isEqualTo(webp.getContentAsByteArray());
        try (var files = Files.list(root.resolve(".thumbnails"))) {
            assertThat(files.map(path -> path.getFileName().toString())).containsExactlyInAnyOrder(
                    cacheName(jpgTag, "jpg"), cacheName(webpTag, "webp"));
        }
        assertThat(Files.readAllBytes(source)).isEqualTo(original);
        Files.setLastModifiedTime(source, FileTime.fromMillis(Files.getLastModifiedTime(source).toMillis() + 5000));
        assertThat(request(URL, "image/webp", webpTag).getStatus()).isEqualTo(200);
    }

    @Test void firstChoiceDiskHitAfterRestartDoesNotDecodeOrRewrite() throws Exception {
        png(root, false);
        byte[] rendered = request(URL, "image/webp", null).getContentAsByteArray();
        Path derivative;
        try (var entries = Files.list(root.resolve(".thumbnails"))) {
            derivative = entries.findFirst().orElseThrow();
        }
        FileTime stamp = Files.getLastModifiedTime(derivative);
        setup(); // new renderer: no in-memory source traits
        try (var imageIo = mockStatic(ImageIO.class, withSettings().mockMaker(INLINE).defaultAnswer(org.mockito.Mockito.CALLS_REAL_METHODS))) {
            var response = request(URL, "image/webp", null);
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(response.getContentType()).isEqualTo("image/webp");
            assertThat(response.getContentAsByteArray()).isEqualTo(rendered);
            imageIo.verifyNoInteractions();
        }
        assertThat(Files.getLastModifiedTime(derivative)).isEqualTo(stamp);
    }

    @ParameterizedTest @CsvSource(delimiter = '|', value = {
            "*/* | image/jpeg", "image/* | image/jpeg",
            "image/avif, */*;q=0.1 | image/jpeg",
            "image/webp;q=0, */*;q=1 | image/jpeg",
            "*/*;q=1, image/*;q=0, image/jpeg;q=0.4 | image/jpeg",
            "image/webp;q=0.3, image/jpeg;q=0.7 | image/jpeg",
            "image/webp;q=0.2, image/*;q=0.9 | image/jpeg",
            "image/webp;q=bogus, image/jpeg | image/jpeg",
            "IMAGE/WEBP;Q=0.9, image/jpeg;q=0.5 | image/webp",
            "image/jpeg, image/webp | image/webp",
            "image/jpeg;q=0, image/png | image/png"
    })
    void qualityAndSpecificity(String accept, String expected) throws Exception {
        png(root, false);
        var response = request(URL, accept, null);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentType()).isEqualTo(expected);
    }

    @ParameterizedTest @ValueSource(strings = {"image/avif", "text/plain", "*/*;q=0",
            "image/*;q=0, */*;q=1", "image/webp;q=0", "image/webp;profile=other", "image/webp;q=oops"})
    void noAcceptableRepresentationReturns406(String accept) throws Exception {
        png(root, false);
        mvc.perform(get(URL).header("Accept", accept).header("If-None-Match", "*"))
                .andExpect(status().isNotAcceptable()).andExpect(header().string("Vary", "Accept"))
                .andExpect(content().bytes(new byte[0]));
        assertThat(root.resolve(".thumbnails")).doesNotExist();
    }

    @Test void alphaSurvivesBothEncodingsAndIsNeverFlattenedForJpeg() throws Exception {
        png(root, true);
        var webp = mvc.perform(get(URL).header("Accept", "image/jpeg;q=0.7", "image/webp"))
                .andExpect(status().isOk()).andExpect(content().contentType("image/webp")).andReturn().getResponse();
        byte[] rgba = decodeWebp(webp.getContentAsByteArray(), 160, 80);
        assertThat(rgba[3] & 255).isZero();
        assertThat(rgba[(159 * 4) + 3] & 255).isEqualTo(128);
        var png = request(URL, "image/webp;q=0, image/*", webp.getHeader("ETag"));
        assertThat(png.getContentType()).isEqualTo("image/png");
        var pixels = ImageIO.read(new ByteArrayInputStream(png.getContentAsByteArray()));
        assertThat(pixels.getWidth()).isEqualTo(160);
        assertThat(pixels.getRGB(159, 0) >>> 24).isEqualTo(128);
        assertThat(request(URL, "image/jpeg", null).getStatus()).isEqualTo(406);
    }

    @Test void unavailableOrFailedEncoderFallsBackOnlyToAnAcceptedFormat() throws Exception {
        png(root, false);
        try (var codec = mockStatic(WebpEncoder.class, withSettings().mockMaker(INLINE))) {
            for (boolean present : List.of(false, true)) {
                // If present, the mocked native write returns false; neither case may publish a .webp.
                codec.when(WebpEncoder::available).thenReturn(present);
                assertThat(request(URL, "image/webp, image/jpeg;q=0.1", null).getContentType()).isEqualTo("image/jpeg");
                assertThat(request(URL, "image/webp", null).getStatus()).isEqualTo(406);
            }
        }
        try (var files = Files.list(root.resolve(".thumbnails"))) {
            assertThat(files.map(path -> path.getFileName().toString())).singleElement().asString().endsWith(".jpg");
        }
        assertThat(request(URL, "image/webp", null).getContentType()).isEqualTo("image/webp");
    }

    @Test void animationIsNotFlattenedOrRelabelled() throws Exception {
        String name = "b".repeat(32) + ".gif";
        Path source = Files.createDirectories(root.resolve(DATE)).resolve(name);
        var writer = ImageIO.getImageWritersByFormatName("gif").next();
        try (var out = ImageIO.createImageOutputStream(source.toFile())) {
            writer.setOutput(out);
            writer.prepareWriteSequence(null);
            for (int rgb : new int[]{0xff303030, 0xff606060}) {
                var frame = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
                frame.setRGB(0, 0, rgb);
                writer.writeToSequence(new IIOImage(frame, null, null), null);
            }
            writer.endWriteSequence();
        } finally { writer.dispose(); }
        String url = ROUTE + DATE + name;
        var response = request(url, "image/webp,image/*;q=0.5", null);
        assertThat(response.getContentType()).isEqualTo("image/gif");
        assertThat(response.getContentAsByteArray()).isEqualTo(Files.readAllBytes(source));
        assertThat(request(url, "image/gif", response.getHeader("ETag")).getStatus()).isEqualTo(304);
        assertThat(request(url, "image/webp", null).getStatus()).isEqualTo(406);
        assertThat(root.resolve(".thumbnails")).doesNotExist();
    }

    @Test void animatedPngKeepsItsFramesAndAlpha() throws Exception {
        // Two generated 4x2 RGBA frames, different colors and alpha, with an 80 ms delay.
        byte[] original = java.util.Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAQAAAACCAYAAAB/qH1jAAAACGFjVEwAAAACAAAAAPONk3AAAAAaZmNUTAAAAAAAAAAE" +
                "AAAAAgAAAAAAAAAAAAIAGQAALEiw6gAAABRJREFUeJxj5BKRU2BAAkzIHBAbAAuSAGAG/w4hAAAAGmZjVEwAAAAB" +
                "AAAABAAAAAIAAAAAAAAAAAACABkAALc7Wj4AAAAYZmRBVAAAAAJ4nGOM6tnXwIAEmJA5IDYAQ4ICKL+Q5+AAAAAA" +
                "SUVORK5CYII=");
        Files.write(Files.createDirectories(root.resolve(DATE)).resolve(NAME), original);
        var response = request(URL, "image/webp, image/png;q=0.4", null);
        assertThat(response.getContentType()).isEqualTo("image/png");
        assertThat(response.getContentAsByteArray()).isEqualTo(original);
        assertThat(request(URL, "image/webp", null).getStatus()).isEqualTo(406);
        assertThat(root.resolve(".thumbnails")).doesNotExist();
    }

    @Test void jpegInputIsResizedAndOversizedSourceIsRejectedBeforeEncoding() throws Exception {
        Path dir = Files.createDirectories(root.resolve(DATE));
        String name = "b".repeat(32) + ".jpg";
        assertThat(ImageIO.write(new BufferedImage(480, 240, BufferedImage.TYPE_INT_RGB), "jpeg",
                dir.resolve(name).toFile())).isTrue();
        var response = request(ROUTE + DATE + name, "image/webp", null);
        assertThat(response.getContentType()).isEqualTo("image/webp");
        decodeWebp(response.getContentAsByteArray(), 160, 80);
        assertThat(ImageIO.write(new BufferedImage(4001, 4000, BufferedImage.TYPE_BYTE_BINARY), "png",
                dir.resolve(NAME).toFile())).isTrue();
        assertThat(request(URL, "image/webp", "*").getStatus()).isEqualTo(400);
    }

    @Test void validationAndTenantScopePrecedeConditionalRequestsAndOriginalFallback() throws Exception {
        var properties = new TenantProperties();
        properties.setEnabled(true);
        FileTime sameTime = FileTime.fromMillis(1700000000000L);
        for (String id : List.of("tenant-a", "tenant-b")) {
            var tenant = new TenantProperties.Tenant();
            tenant.setHosts(List.of(id + ".example.test"));
            properties.getTenants().put(id, tenant);
            Files.setLastModifiedTime(png(root.resolve(id), false), sameTime);
        }
        ReflectionTestUtils.setField(controller, "tenantProperties", properties);
        ReflectionTestUtils.setField(controller, "tenantRegistry", new TenantRegistry(properties));
        String tag;
        try (var ignored = TenantContext.open("tenant-a")) {
            tag = request(URL, "image/webp", null).getHeader("ETag");
            assertThat(tag).isNotBlank();
            assertThat(request(ROUTE + "tenant-b/" + DATE + NAME, "image/webp", tag).getStatus()).isEqualTo(404);
            assertThat(request(ROUTE + "private/11/01/" + NAME, "image/webp", "*").getStatus()).isEqualTo(404);
            assertThat(request(URL.replace("/160/", "/999/"), "image/webp", "*").getStatus()).isEqualTo(404);
        }
        try (var ignored = TenantContext.open("tenant-b")) {
            var response = request(URL, "image/webp", tag);
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(response.getHeader("ETag")).isNotEqualTo(tag);
        }
        assertThat(request(URL, "image/webp", tag).getStatus()).isEqualTo(404);
    }

    @Test void corruptOrMismatchedMediaIsNeverServedAsAnOriginal() throws Exception {
        Path source = png(root, false);
        String renamed = "b".repeat(32) + ".gif";
        Files.move(source, source.resolveSibling(renamed));
        assertThat(request(ROUTE + DATE + renamed, "image/*", "*").getStatus()).isEqualTo(404);
        Files.writeString(source, "<svg/>");
        assertThat(request(URL, "image/webp, image/*", "*").getStatus()).isEqualTo(404);
        assertThat(root.resolve(".thumbnails")).doesNotExist();
    }

    private MockHttpServletResponse request(String url, String accept, String ifNoneMatch) throws Exception {
        var req = get(url);
        if (accept != null) req.header("Accept", accept);
        if (ifNoneMatch != null) req.header("If-None-Match", ifNoneMatch);
        return mvc.perform(req).andReturn().getResponse();
    }

    private static Path png(Path dir, boolean alpha) throws Exception {
        Path file = Files.createDirectories(dir.resolve(DATE)).resolve(NAME);
        var image = new BufferedImage(320, 160, alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 160; y++) for (int x = 0; x < 320; x++)
            image.setRGB(x, y, (alpha ? (x < 160 ? 0 : 0x80000000) : 0xff000000) | 0x00a04020);
        assertThat(ImageIO.write(image, "png", file.toFile())).isTrue();
        return file;
    }

    private static String cacheName(String tag, String extension) {
        return tag.substring(tag.indexOf('"') + 1, tag.lastIndexOf('"')) + "." + extension;
    }

    interface Decoder extends Library {
        int WebPGetInfo(byte[] encoded, WebpEncoder.SizeT size, IntByReference width, IntByReference height);
        Pointer WebPDecodeRGBAInto(byte[] encoded, WebpEncoder.SizeT size, byte[] rgba,
                                   WebpEncoder.SizeT outputSize, int stride);
    }

    private static WebpEncoder.SizeT size(int value) {
        var size = new WebpEncoder.SizeT();
        size.setValue(value);
        return size;
    }

    private static byte[] decodeWebp(byte[] bytes, int w, int h) {
        assertThat(new String(bytes, 0, 4, US_ASCII)).isEqualTo("RIFF");
        assertThat(new String(bytes, 8, 4, US_ASCII)).isEqualTo("WEBP");
        var decoder = Native.load(Platform.isLinux() ? "libwebp.so.7" : Platform.isWindows() ? "libwebp-7" : "webp", Decoder.class);
        var width = new IntByReference();
        var height = new IntByReference();
        assertThat(decoder.WebPGetInfo(bytes, size(bytes.length), width, height)).isNotZero();
        assertThat(width.getValue()).isEqualTo(w);
        assertThat(height.getValue()).isEqualTo(h);
        byte[] rgba = new byte[w * h * 4];
        assertThat(decoder.WebPDecodeRGBAInto(bytes, size(bytes.length), rgba, size(rgba.length), w * 4)).isNotNull();
        return rgba;
    }
}
