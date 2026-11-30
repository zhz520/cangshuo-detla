package com.delta.admin;

import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantProperties;
import com.delta.player.service.WithdrawProofReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

class WithdrawProofReaderTest {
    private static final String IMAGE = "2026/11/25/0123456789abcdef0123456789abcdef.png";
    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/mgkAAAAASUVORK5CYII=");
    @TempDir Path folder;

    @Test void usesOnlyVerifiedLocalImageAndReturnsActualMime() throws Exception {
        write(folder, IMAGE, PNG);
        var reader = new WithdrawProofReader(folder.toString(), new TenantProperties());
        assertThat(reader.open("/file/" + IMAGE, "520.example").orElseThrow().type()).isEqualTo(MediaType.IMAGE_PNG);
        assertThat(reader.open("https://520.example/file/" + IMAGE, "520.example").orElseThrow().bytes()).isEqualTo(PNG);
        assertThat(reader.open("https://elsewhere.example/file/" + IMAGE, "520.example")).isEmpty();
        assertThat(reader.open("/file/" + IMAGE + "?payload=x", "520.example")).isEmpty();
        assertThat(reader.open("/file/../" + IMAGE, "520.example")).isEmpty();
        assertThat(reader.open("/file/%2e%2e/" + IMAGE, "520.example")).isEmpty();
        write(folder, IMAGE, "<svg onload='alert(1)'></svg>".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(reader.open("/file/" + IMAGE, "520.example")).isEmpty();
    }

    @Test void sharedTenantCannotReadOtherTenantEvenWithSameName() throws Exception {
        write(folder.resolve("first"), IMAGE, PNG);
        write(folder.resolve("second"), IMAGE, PNG);
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        var reader = new WithdrawProofReader(folder.toString(), props);
        assertThat(reader.open("/file/" + IMAGE, "520.example")).isEmpty();
        try (var ignored = TenantContext.open("first")) {
            assertThat(reader.open("/file/first/" + IMAGE, "520.example")).isPresent();
            assertThat(reader.open("/file/" + IMAGE, "520.example")).isPresent();
            assertThat(reader.open("/file/second/" + IMAGE, "520.example")).isEmpty();
        }
    }

    @Test void sizeLimitIsEnforcedBeforeResponding() throws Exception {
        byte[] tooLarge = java.util.Arrays.copyOf(PNG, 10 * 1024 * 1024 + 1);
        write(folder, IMAGE, tooLarge);
        var reader = new WithdrawProofReader(folder.toString(), new TenantProperties());
        assertThat(reader.open("/file/" + IMAGE, "520.example")).isEmpty();
    }

    private void write(Path root, String path, byte[] bytes) throws Exception {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
    }
}
