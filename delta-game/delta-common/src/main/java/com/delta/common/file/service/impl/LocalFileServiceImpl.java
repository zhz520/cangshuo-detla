package com.delta.common.file.service.impl;

import com.delta.common.file.service.FileService;
import com.delta.common.file.service.BoundedImageEncoding;
import com.delta.common.file.service.PublicImageEvents;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantProperties;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

@Service
public class LocalFileServiceImpl implements FileService {
    @Value("${file.upload.path:/data/upload}")
    private String uploadPath;
    @Value("${file.upload.url-prefix:/upload/}")
    private String urlPrefix;
    @Value("${file.upload.image-max-kib:500}")
    private int imageMaxKib = 500;
    @Autowired(required = false)
    private TenantProperties tenantProperties;

    @Autowired(required = false)
    private ApplicationEventPublisher events;

    @Override
    public String upload(MultipartFile file) throws Exception { return upload(file, false); }

    @Override
    public String uploadPoster(MultipartFile file) throws Exception { return upload(file, true); }

    @Override
    public String uploadImageBytes(byte[] bytes, String filename) throws Exception {
        if (bytes == null || bytes.length == 0 || bytes.length > 2 * 1024 * 1024)
            throw new com.delta.common.exception.BusinessException(400, "头像图片须在 2MB 以内");
        String safeName = filename == null || filename.isBlank() ? "avatar.jpg" : filename;
        return upload(new InMemoryImageFile(bytes, safeName), false);
    }

    private static final class InMemoryImageFile implements MultipartFile {
        private final byte[] bytes;
        private final String name;
        InMemoryImageFile(byte[] bytes, String name) { this.bytes = bytes; this.name = name; }
        @Override public String getName() { return "file"; }
        @Override public String getOriginalFilename() { return name; }
        @Override public String getContentType() { return "image/jpeg"; }
        @Override public boolean isEmpty() { return bytes.length == 0; }
        @Override public long getSize() { return bytes.length; }
        @Override public byte[] getBytes() { return bytes; }
        @Override public java.io.InputStream getInputStream() { return new java.io.ByteArrayInputStream(bytes); }
        @Override public void transferTo(java.io.File dest) throws IOException { Files.write(dest.toPath(), bytes); }
    }

    /** 按当前租户生成文件路径；图片校验和限额编码通过后才原子发布。 */
    private String upload(MultipartFile file, boolean poster) throws Exception {
        if(file==null || file.isEmpty() || file.getSize()>10*1024*1024)
            throw new com.delta.common.exception.BusinessException(400,"上传文件须在10MB以内");
        String original=file.getOriginalFilename()==null?"":file.getOriginalFilename().toLowerCase(java.util.Locale.ROOT);
        String extension=original.contains(".")?original.substring(original.lastIndexOf('.')+1):"";
        boolean image=java.util.Set.of("jpg","jpeg","png","gif").contains(extension);
        boolean audio=java.util.Set.of("mp3","m4a","wav","aac","ogg","webm").contains(extension);
        if(!image && !audio) throw new com.delta.common.exception.BusinessException(400,"仅支持JPG、PNG、GIF图片或受支持的语音文件");
        String datePath = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy/MM/dd"));
        String tenantId=tenantProperties!=null&&tenantProperties.isEnabled()?TenantContext.requireId():null;
        Path dir = (tenantId==null?Paths.get(uploadPath, datePath):Paths.get(uploadPath, tenantId, datePath))
                .toAbsolutePath().normalize();
        Files.createDirectories(dir);
        if (!dir.equals(dir.toRealPath())) throw new IOException("redirected upload directory");

        String fileName = UUID.randomUUID().toString().replace("-", "") + "." + extension;

        Path target = dir.resolve(fileName);
        BoundedImageEncoding.Info info = null;
        long encodedBytes = 0;
        if(image) {
            Path temp = Files.createTempFile(dir, ".upload-", ".tmp");
            try {
                String encoded;
                long limit = poster ? BoundedImageEncoding.POSTER_LIMIT
                        : Math.max(200, Math.min(500, imageMaxKib)) * 1024L;
                try(var input=file.getInputStream()) {
                    encoded = BoundedImageEncoding.encodeUpload(input, extension, temp, limit);
                } catch (IOException invalid) {
                    throw new com.delta.common.exception.BusinessException(400, "图片内容无效或分辨率超限");
                }
                if (encoded == null) throw new com.delta.common.exception.BusinessException(400, "图片超过 "
                        + limit / 1024 + " KB，请缩小图片或减少动图帧数后重试");
                fileName = UUID.randomUUID().toString().replace("-", "") + "." + encoded;
                target = dir.resolve(fileName);
                info = BoundedImageEncoding.header(temp);
                encodedBytes = Files.size(temp);
                Files.move(temp, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(temp);
            }
        } else {
            byte[] bytes;
            try(var input=file.getInputStream()){bytes=input.readNBytes(16);}
            boolean recognized=bytes.length>=4 && (bytes[0]=='I'&&bytes[1]=='D'&&bytes[2]=='3'
                    ||(bytes[0]&255)==255&&((bytes[1]&224)==224)
                    ||bytes.length>=12&&bytes[0]=='R'&&bytes[1]=='I'&&bytes[2]=='F'&&bytes[3]=='F'&&bytes[8]=='W'&&bytes[9]=='A'&&bytes[10]=='V'&&bytes[11]=='E'
                    ||bytes.length>=8&&bytes[4]=='f'&&bytes[5]=='t'&&bytes[6]=='y'&&bytes[7]=='p'
                    ||bytes[0]=='O'&&bytes[1]=='g'&&bytes[2]=='g'&&bytes[3]=='S'
                    ||(bytes[0]&255)==26&&(bytes[1]&255)==69&&(bytes[2]&255)==223&&(bytes[3]&255)==163);
            if(!recognized) throw new com.delta.common.exception.BusinessException(400,"音频内容无效");
            file.transferTo(target.toFile());
        }
        String prefix=urlPrefix.endsWith("/")?urlPrefix:urlPrefix+"/";
        String relative = (tenantId==null?"":tenantId+"/") + datePath + "/" + fileName;
        if (info != null && events != null)
            events.publishEvent(new PublicImageEvents.Uploaded(tenantId, "/file/" + relative,
                    file.getOriginalFilename(), encodedBytes, info));
        return prefix + relative;
    }
}
