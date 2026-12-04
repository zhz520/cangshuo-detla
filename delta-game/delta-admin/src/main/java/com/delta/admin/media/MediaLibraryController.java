package com.delta.admin.media;

import com.delta.common.annotation.OpLog;
import com.delta.common.domain.R;
import com.delta.common.exception.BusinessException;
import com.delta.common.security.service.StaffPermissions;
import com.delta.common.security.utils.SecurityUtils;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpHeaders;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import java.io.IOException;
import java.util.List;


@RestController
@RequestMapping("/admin/media")
public class MediaLibraryController {
    private static final String ADMIN = "hasRole('ADMIN') and @staffPermissions.allowed('system.manage')";
    private final MediaLibraryService media;
    private final StaffPermissions permissions;
    private final MediaMaintenance maintenance;
    private final MediaDeletion deletion;
    private final ObjectMapper mapper;

    MediaLibraryController(MediaLibraryService media, StaffPermissions permissions,
                           MediaMaintenance maintenance, MediaDeletion deletion, ObjectMapper mapper) {
        this.media = media;
        this.permissions = permissions;
        this.maintenance = maintenance;
        this.deletion = deletion;
        this.mapper = mapper;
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
        var from = MediaLibraryService.parseDate(createdFrom);
        var to = MediaLibraryService.parseDate(createdTo);
        boolean readOnly = demo();
        if (!readOnly) maintenance.firstOpen();
        return R.ok(media.list(page, size, keyword, pinned, sort, from, to, readOnly));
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
                    + "只有完整扫描的零引用才能自动清理。扫描不返回业务字段原文。")
    public R<MediaReferenceScanner.Result> references(@PathVariable long id) {
        return R.ok(media.references(id));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize(ADMIN)
    @io.swagger.v3.oas.annotations.Operation(summary = "删除媒体",
            description = "扫描不完整或锁定时拒绝；确认被引用时可 force=true 重新提交。")
    @OpLog(module = "media", operation = "删除媒体")
    public ResponseEntity<R<MediaDeletion.Deletion>> delete(@PathVariable long id,
                @RequestParam(defaultValue = "false") boolean force) {
        requireWritable();
        var result = deletion.delete(id, force, false);
        if (result.deleted()) return ResponseEntity.ok(R.ok(result));
        String message = switch (result.reason()) {
            case "PINNED" -> "图片已锁定，请先取消保留";
            case "REFERENCES_FOUND" -> "图片仍被引用，请查看引用位置";
            default -> "无法完整核对引用或文件状态，未删除图片";
        };
        R<MediaDeletion.Deletion> rejection = R.fail(409, message);
        rejection.setData(result);
        return ResponseEntity.status(409).body(rejection);
    }

    public record DeleteRequest(List<Long> ids, boolean force) {}

    @PostMapping("/delete-batch")
    @PreAuthorize(ADMIN)
    @OpLog(module = "media", operation = "批量删除媒体")
    public R<MediaMaintenance.Batch> deleteBatch(@RequestBody DeleteRequest request) {
        requireWritable();
        return R.ok(maintenance.deleteBatch(request.ids(), request.force()));
    }

    public record MaintenanceRequest(List<Long> ids) {}

    @PostMapping("/maintenance/{action}")
    @PreAuthorize(ADMIN)
    @OpLog(module = "media", operation = "维护媒体")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @io.swagger.v3.oas.annotations.media.Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = MaintenanceRequest.class)))
    public R<MediaMaintenance.JobStatus> maintain(
            @PathVariable String action,
            @RequestHeader(value = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
            @io.swagger.v3.oas.annotations.Parameter(hidden = true) @RequestBody(required = false) byte[] body) {
        requireWritable();
        if (body == null || body.length == 0) return R.ok(maintenance.start(action, null));
        MediaType type;
        try {
            type = contentType == null ? null : MediaType.parseMediaType(contentType);
        } catch (InvalidMediaTypeException invalid) {
            throw new BusinessException(400, "媒体库请求参数格式无效");
        }
        if (type == null || (!MediaType.APPLICATION_JSON.includes(type)
                && !new MediaType("application", "*+json").includes(type)))
            throw new BusinessException(415, "媒体维护请求体必须是 JSON");
        MaintenanceRequest request;
        try {
            request = mapper.readerFor(MaintenanceRequest.class)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readValue(body);
        } catch (IOException malformed) {
            throw new BusinessException(400, "媒体库请求参数格式无效");
        }
        return R.ok(maintenance.start(action, request == null ? null : request.ids()));
    }

    @GetMapping("/maintenance/status")
    @PreAuthorize(ADMIN)
    public R<MediaMaintenance.JobStatus> maintenanceStatus() {
        requireWritable();
        return R.ok(maintenance.status(null, false));
    }

    @PostMapping("/maintenance/{id}/stop")
    @PreAuthorize(ADMIN)
    @OpLog(module = "media", operation = "停止媒体维护")
    public R<MediaMaintenance.JobStatus> stopMaintenance(@PathVariable String id) {
        requireWritable();
        return R.ok(maintenance.status(id, true));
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
