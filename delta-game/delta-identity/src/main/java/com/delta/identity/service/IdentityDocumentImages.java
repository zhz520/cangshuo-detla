package com.delta.identity.service;

import com.delta.common.exception.BusinessException;
import com.delta.common.file.service.ImageEncoding;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.multipart.MultipartFile;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.Semaphore;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class IdentityDocumentImages {
    private static final Semaphore IMAGE_DECODE_SLOTS = new Semaphore(2, true);

    @Value("${identity.encryption-key}")
    private String encryptionKey;

    record EncodedImage(String base64, String mimeType) {}

    EncodedImage encode(MultipartFile file) throws Exception {
        if (file == null || file.isEmpty()) throw new BusinessException(400, "请选择证件照片");
        if (file.getSize() > 8L * 1024 * 1024) throw new BusinessException(400, "证件照片不能超过8MB");
        if (!IMAGE_DECODE_SLOTS.tryAcquire()) throw new BusinessException(429, "证件照片正在处理中，请稍后重试");
        try {
            BufferedImage source;
            try (var input = ImageIO.createImageInputStream(file.getInputStream())) {
                if (input == null) throw new BusinessException(400, "无法识别证件照片");
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) throw new BusinessException(400, "无法识别证件照片");
                var reader = readers.next();
                try {
                    reader.setInput(input, true, true);
                    String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                    if (!Set.of("jpeg", "jpg", "png").contains(format)) throw new BusinessException(400, "证件照片仅支持JPG或PNG");
                    int width = reader.getWidth(0), height = reader.getHeight(0);
                    if (width < 160 || height < 100) throw new BusinessException(400, "证件照片尺寸过小");
                    if (width > 4000 || height > 4000 || (long) width * height > 10_000_000L) throw new BusinessException(400, "证件照片分辨率过大");
                    source = reader.read(0);
                } finally { reader.dispose(); }
            }
            if (source == null) throw new BusinessException(400, "无法识别证件照片");
            BufferedImage image = ImageEncoding.resize(source, 1600, 1600);
            try (var output = new ByteArrayOutputStream()) {
                BufferedImage rgb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
                var graphics = rgb.createGraphics();
                try { graphics.drawImage(image, 0, 0, null); } finally { graphics.dispose(); }
                if (!ImageIO.write(rgb, "jpg", output)) throw new BusinessException(400, "证件照片处理失败");
                return new EncodedImage(encrypt(output.toByteArray()), "image/jpeg");
            }
        } finally {
            IMAGE_DECODE_SLOTS.release();
        }
    }

    public String dataUrl(Object data, Object mime) {
        return data == null || mime == null ? null : "data:" + mime + ";base64," + decrypt(String.valueOf(data));
    }

    private SecretKeySpec encryptionSecret() throws Exception {
        return new SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(encryptionKey.getBytes(StandardCharsets.UTF_8)), "AES");
    }

    private String encrypt(byte[] plain) throws Exception {
        byte[] iv = new byte[12]; new SecureRandom().nextBytes(iv);
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, encryptionSecret(), new GCMParameterSpec(128, iv));
        byte[] encrypted = cipher.doFinal(plain), packed = new byte[iv.length + encrypted.length];
        System.arraycopy(iv, 0, packed, 0, iv.length); System.arraycopy(encrypted, 0, packed, iv.length, encrypted.length);
        return Base64.getEncoder().encodeToString(packed);
    }

    private String decrypt(String encoded) {
        try {
            byte[] packed = Base64.getDecoder().decode(encoded), iv = Arrays.copyOfRange(packed, 0, 12);
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, encryptionSecret(), new GCMParameterSpec(128, iv));
            return Base64.getEncoder().encodeToString(cipher.doFinal(Arrays.copyOfRange(packed, 12, packed.length)));
        } catch (Exception error) {
            throw new IllegalStateException("证件照片解密失败", error);
        }
    }
}
