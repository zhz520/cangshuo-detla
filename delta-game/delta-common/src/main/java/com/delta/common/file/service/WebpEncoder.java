package com.delta.common.file.service;

import com.sun.jna.IntegerType;
import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.PointerByReference;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Only resized RGBA pixels, never uploaded container bytes, enter the system libwebp encoder. */
final class WebpEncoder {
    private WebpEncoder() {}

    // size_t is pointer-sized (not C long on Win64).
    public static final class SizeT extends IntegerType {
        public SizeT() { super(Native.SIZE_T_SIZE, 0, true); }
    }

    interface Codec extends Library {
        int WebPGetEncoderVersion();
        SizeT WebPEncodeRGBA(byte[] rgba, int width, int height, int stride, float quality,
                             PointerByReference output);
        void WebPFree(Pointer allocation);
    }

    private static final class Holder {
        static final Codec CODEC = load();

        private static Codec load() {
            try {
                // Alpine ships the versioned runtime library, not the -dev linker symlink.
                String name = Platform.isLinux() ? "libwebp.so.7" : Platform.isWindows() ? "libwebp-7" : "webp";
                Codec codec = Native.load(name, Codec.class);
                return codec.WebPGetEncoderVersion() >= 0x010302 ? codec : null;
            } catch (LinkageError unavailable) {
                return null;
            }
        }
    }

    static boolean available() { return Holder.CODEC != null; }

    static boolean write(BufferedImage image, Path target) throws IOException {
        Codec codec = Holder.CODEC;
        if (codec == null) return false;
        int width = image.getWidth(), height = image.getHeight(), stride = width * 4;
        byte[] rgba = new byte[stride * height];
        int[] row = new int[width];
        for (int y = 0, i = 0; y < height; y++) {
            image.getRGB(0, y, width, 1, row, 0, width);
            for (int argb : row) {
                rgba[i++] = (byte) (argb >>> 16);
                rgba[i++] = (byte) (argb >>> 8);
                rgba[i++] = (byte) argb;
                rgba[i++] = (byte) (argb >>> 24);
            }
        }
        PointerByReference output = new PointerByReference();
        try {
            long size = codec.WebPEncodeRGBA(rgba, width, height, stride, 82f, output).longValue();
            if (size <= 0 || size > Integer.MAX_VALUE || output.getValue() == null) return false;
            Files.write(target, output.getValue().getByteArray(0, (int)size));
            return true;
        } finally {
            if (output.getValue() != null) codec.WebPFree(output.getValue());
        }
    }
}
