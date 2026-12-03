package com.delta.common.file.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BoundedImageEncodingTest {
    @TempDir Path root;

    @Test void reducesLargeRasterWithoutChangingPngEncodingOrAlpha() throws Exception {
        var source = new BufferedImage(1200, 1200, BufferedImage.TYPE_INT_ARGB);
        var random = new Random(1390);
        for (int y = 0; y < source.getHeight(); y++) {
            for (int x = 0; x < source.getWidth(); x++) source.setRGB(x, y, random.nextInt() & 0x7fffffff);
        }
        Path original = root.resolve("media.png");
        assertThat(ImageIO.write(source, "png", original.toFile())).isTrue();
        Path staging = Files.createTempFile(root, ".resize-", ".tmp");
        try (var input = Files.newInputStream(original)) {
            // Compressed content must remain PNG with alpha; a low target can be unattainable.
            assertThat(BoundedImageEncoding.encode(input, "png", staging, 1024L * 1024)).isTrue();
        }
        assertThat(Files.size(staging)).isLessThanOrEqualTo(1024L * 1024);
        assertThat(BoundedImageEncoding.inspect(staging).format()).isEqualTo("png");
        assertThat(ImageIO.read(staging.toFile()).getColorModel().hasAlpha()).isTrue();
        Files.move(staging, original, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        assertThat(ImageIO.read(original.toFile()).getWidth()).isBetween(128, 1199);
    }

    @Test void posterKeepsTallLayoutWhileOrdinaryUploadStaysSmall() throws Exception {
        var source = new BufferedImage(920, 4600, BufferedImage.TYPE_INT_RGB);
        var random = new Random(1391);
        for (int y = 0; y < source.getHeight(); y++)
            for (int x = 0; x < source.getWidth(); x++) source.setRGB(x, y, random.nextInt());
        Path original = root.resolve("poster.jpg");
        assertThat(ImageIO.write(source, "jpg", original.toFile())).isTrue();
        Path poster = Files.createTempFile(root, "poster-", ".tmp");
        Path normal = Files.createTempFile(root, "normal-", ".tmp");
        try (var in = Files.newInputStream(original)) {
            assertThat(BoundedImageEncoding.encodeUpload(in, "jpg", poster, BoundedImageEncoding.POSTER_LIMIT)).isEqualTo("jpg");
        }
        try (var in = Files.newInputStream(original)) {
            assertThat(BoundedImageEncoding.encodeUpload(in, "jpg", normal, BoundedImageEncoding.NORMAL_LIMIT)).isEqualTo("jpg");
        }
        assertThat(Files.size(poster)).isLessThanOrEqualTo(BoundedImageEncoding.POSTER_LIMIT);
        assertThat(ImageIO.read(poster.toFile()).getHeight()).isGreaterThan(1920);
        assertThat(Files.size(normal)).isLessThanOrEqualTo(BoundedImageEncoding.NORMAL_LIMIT);
        assertThat(ImageIO.read(normal.toFile()).getHeight()).isLessThanOrEqualTo(1920);
    }

    @Test void rejectsDisguisedUploadsAndWillNotTurnGifIntoAStill() throws Exception {
        Path gif = root.resolve("motion.gif");
        var source = new BufferedImage(16, 16, BufferedImage.TYPE_BYTE_INDEXED);
        var writer = ImageIO.getImageWritersByFormatName("gif").next();
        try (var target = ImageIO.createImageOutputStream(gif.toFile())) {
            writer.setOutput(target);
            writer.prepareWriteSequence(null);
            writer.writeToSequence(new javax.imageio.IIOImage(source, null, null), null);
            writer.writeToSequence(new javax.imageio.IIOImage(source, null, null), null);
            writer.endWriteSequence();
        } finally { writer.dispose(); }
        assertThat(BoundedImageEncoding.inspect(gif).animated()).isTrue();
        var staging = Files.createTempFile(root, ".upload-", ".tmp");
        byte[] exact = Files.readAllBytes(gif);
        assertThatThrownBy(() -> BoundedImageEncoding.encodeUpload(new ByteArrayInputStream(exact),
                "png", staging, 500L * 1024)).isInstanceOf(IOException.class);
        assertThat(BoundedImageEncoding.encode(new ByteArrayInputStream(exact), "gif", staging, 500L * 1024)).isTrue();
        assertThat(Files.readAllBytes(staging)).isEqualTo(exact);
    }
}
