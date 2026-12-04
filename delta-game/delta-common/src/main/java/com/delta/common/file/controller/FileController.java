package com.delta.common.file.controller;

import com.delta.common.domain.R;
import com.delta.common.file.service.FileService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.security.access.prepost.PreAuthorize;
import com.delta.common.exception.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import java.util.Set;

@RestController
@RequestMapping("/common/file")
@RequiredArgsConstructor
public class FileController {
    private final FileService fileService;
    private final com.delta.common.security.service.StaffPermissions staffPermissions;
    private final com.delta.common.security.service.RateLimitService limits;

    /** 按身份限制上传；游客只能上传小图，海报上传仅开放给非演示管理员。 */
    @PostMapping("/upload")
    public R<String> upload(@RequestParam("file") MultipartFile file, HttpServletRequest request,
                            @RequestParam(defaultValue = "false") boolean poster) throws Exception {
        checkUploadRate(request);
        if ("GUEST".equals(com.delta.common.security.utils.SecurityUtils.getUserType())) {
            if(file.getSize()>5*1024*1024) throw new BusinessException(400,"游客图片须在5MB以内");
            String name=file.getOriginalFilename()==null?"":file.getOriginalFilename().toLowerCase(Locale.ROOT);
            String ext=name.contains(".")?name.substring(name.lastIndexOf('.')+1):"";
            if(!Set.of("jpg","jpeg","png","gif").contains(ext))
                throw new BusinessException(400,"游客仅可上传订单、投诉或聊天图片");
        }
        if (poster) {
            var identity = com.delta.common.security.utils.SecurityUtils.getUserType();
            if (!"ADMIN".equals(identity) || staffPermissions.forStaff(
                    com.delta.common.security.utils.SecurityUtils.getUserId(), identity).contains("demo.read"))
                throw new BusinessException(403, "仅管理员可上传商品或轮播海报");
        }
        if (poster) {
            String fileName = java.util.Objects.toString(file.getOriginalFilename(), "").toLowerCase(Locale.ROOT);
            if (!fileName.matches(".*\\.(jpe?g|png|gif)$"))
                throw new BusinessException(400, "海报仅支持 JPG、PNG、GIF 图片");
        }
        String url = poster ? fileService.uploadPoster(file) : fileService.upload(file);
        return R.ok(url);
    }

    /** 打手主页语音走独立的格式和大小约束，不沿用普通图片上传规则。 */
    @PostMapping("/profile-audio")
    @PreAuthorize("hasAnyRole('ADMIN','PLAYER')")
    public R<String> profileAudio(@RequestParam("file") MultipartFile file) throws Exception {
        checkUploadRate(null);
        String name=file.getOriginalFilename()==null?"":file.getOriginalFilename().toLowerCase(Locale.ROOT);
        String ext=name.substring(name.lastIndexOf('.')+1);
        if(file.isEmpty()||file.getSize()>10*1024*1024) throw new BusinessException(400,"语音文件大小须在10MB以内");
        if(!Set.of("mp3","m4a","wav","aac","ogg","webm").contains(ext)) throw new BusinessException(400,"请上传mp3、m4a、wav、aac、ogg或webm音频");
        byte[] bytes;
        try(var input=file.getInputStream()) { bytes=input.readNBytes(16); }
        boolean audio=bytes.length>=4 && (
            bytes[0]=='I'&&bytes[1]=='D'&&bytes[2]=='3' ||
            (bytes[0]&255)==255&&((bytes[1]&224)==224) ||
            bytes[0]=='R'&&bytes[1]=='I'&&bytes[2]=='F'&&bytes[3]=='F'&&bytes.length>=12&&bytes[8]=='W'&&bytes[9]=='A'&&bytes[10]=='V'&&bytes[11]=='E' ||
            bytes.length>=8&&bytes[4]=='f'&&bytes[5]=='t'&&bytes[6]=='y'&&bytes[7]=='p' ||
            bytes[0]=='O'&&bytes[1]=='g'&&bytes[2]=='g'&&bytes[3]=='S' ||
            (bytes[0]&255)==26&&(bytes[1]&255)==69&&(bytes[2]&255)==223&&(bytes[3]&255)==163);
        if(!audio) throw new BusinessException(400,"无法识别该音频文件");
        return R.ok(fileService.upload(file));
    }

    private void checkUploadRate(HttpServletRequest request) {
        String type=com.delta.common.security.utils.SecurityUtils.getUserType();
        String actor=type+":"+com.delta.common.security.utils.SecurityUtils.getUserId();
        boolean staff="ADMIN".equals(type)||"CS".equals(type);
        boolean guest="GUEST".equals(type);
        limits.check("upload-minute:"+actor,staff?60:guest?5:10,60);
        limits.check("upload-day:"+actor,staff?1000:guest?10:100,86400);
        if(guest && request!=null) {
            String ip=request.getRemoteAddr();
            if(ip!=null && !ip.isBlank()) limits.check("upload-guest-ip:"+ip,20,86400);
        }
    }
}
