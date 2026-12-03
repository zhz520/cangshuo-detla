package com.delta.admin.media;

import com.delta.common.annotation.OpLog;
import com.delta.common.domain.R;
import com.delta.common.exception.BusinessException;
import com.delta.common.security.service.StaffPermissions;
import com.delta.common.security.utils.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;


@RestController
@RequestMapping("/admin/media")
public class MediaLibraryController {
    private static final String ADMIN = "hasRole('ADMIN') and @staffPermissions.allowed('system.manage')";
    private final MediaLibraryService media;
    private final StaffPermissions permissions;

    MediaLibraryController(MediaLibraryService media, StaffPermissions permissions) {
        this.media = media;
        this.permissions = permissions;
    }

    @GetMapping({"", "/"})
    @PreAuthorize(ADMIN)
    @io.swagger.v3.oas.annotations.Operation(summary = "列出租户已索引图片",
            description = "total 是筛选后的数量；summary 是当前租户的已索引图片总量和字节数，不随筛选变化。"
                    + "sort 支持 created_desc、size_desc、size_asc；createdFrom 和 createdTo 均包含当日。")
    public R<MediaLibraryService.Page> list(@RequestParam(defaultValue = "1") int page,
                                           @RequestParam(defaultValue = "20") int size,
                                           @RequestParam(required = false) String keyword,
                                           @RequestParam(required = false) Boolean pinned,
                                           @RequestParam(defaultValue = "created_desc") String sort,
                                           @RequestParam(required = false) String createdFrom,
                                           @RequestParam(required = false) String createdTo) {
        return R.ok(media.list(page, size, keyword, pinned, sort,
                MediaLibraryService.parseDate(createdFrom), MediaLibraryService.parseDate(createdTo), demo()));
    }

    @PostMapping(value = "/upload", consumes = "multipart/form-data")
    @PreAuthorize(ADMIN)
    @OpLog(module = "media", operation = "上传媒体")
    public R<MediaAsset> upload(@RequestParam("file") MultipartFile file,
                                @RequestParam(defaultValue = "false") boolean pinned) {
        requireWritable();
        return R.ok(media.upload(file, pinned));
    }

    public record PinRequest(Boolean pinned) {}

    @PatchMapping("/{id}/pin")
    @PreAuthorize(ADMIN)
    @OpLog(module = "media", operation = "调整媒体固定保留")
    public R<MediaAsset> pin(@PathVariable long id, @RequestBody PinRequest request) {
        requireWritable();
        if (request.pinned() == null) throw new BusinessException(400, "请选择是否固定保留");
        return R.ok(media.pin(id, request.pinned()));
    }

    public record NameRequest(String name) {}

    @PatchMapping("/{id}/name")
    @PreAuthorize(ADMIN)
    @OpLog(module = "media", operation = "修改媒体显示名称")
    public R<MediaAsset> rename(@PathVariable long id, @RequestBody NameRequest request) {
        requireWritable();
        return R.ok(media.rename(id, request.name()));
    }

    @PostMapping(value = "/{id}/replace", consumes = "multipart/form-data")
    @PreAuthorize(ADMIN)
    @OpLog(module = "media", operation = "替换媒体")
    public R<MediaAsset> replace(@PathVariable long id, @RequestParam("file") MultipartFile file) {
        requireWritable();
        return R.ok(media.replace(id, file));
    }

    @PostMapping("/{id}/compress")
    @PreAuthorize(ADMIN)
    @OpLog(module = "media", operation = "压缩媒体")
    public R<MediaLibraryService.Compression> compress(@PathVariable long id) {
        requireWritable();
        return R.ok(media.compress(id));
    }

    @GetMapping("/{id}/references")
    @PreAuthorize(ADMIN)
    @io.swagger.v3.oas.annotations.Operation(summary = "查找已识别的媒体引用",
            description = "仅列出当前租户中有正向证据的引用位置。UNKNOWN 或无匹配项并不表示无引用，"
                    + "deleteAllowed 始终为 false。扫描不返回业务字段原文。")
    public R<MediaReferenceScanner.Result> references(@PathVariable long id) {
        return R.ok(media.references(id));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize(ADMIN)
    @io.swagger.v3.oas.annotations.Operation(summary = "删除媒体（当前禁用）",
            description = "没有覆盖全部业务引用写入的提交保护，始终拒绝删除原图。")
    @OpLog(module = "media", operation = "请求删除媒体")
    public R<Void> delete(@PathVariable long id) {
        requireWritable();
        media.rejectDeletion(id);
        return R.ok();
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<R<Void>> businessError(BusinessException error) {
        return ResponseEntity.status(error.getCode()).body(R.fail(error.getCode(), error.getMessage()));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<R<Void>> authorizationError() {
        return ResponseEntity.status(403).body(R.fail(403, "无权限访问"));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<R<Void>> invalidParameter() {
        return ResponseEntity.badRequest().body(R.fail(400, "媒体库请求参数格式无效"));
    }

    private boolean demo() {
        return permissions.forStaff(SecurityUtils.getUserId(), "ADMIN").contains("demo.read");
    }

    private void requireWritable() {
        if (demo()) throw new BusinessException(403, "演示账号只能查看媒体库");
    }
}
