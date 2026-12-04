package com.delta.identity.controller;

import com.delta.identity.service.IdentityApplicationService;
import com.delta.identity.service.IdentityDocumentImages;
import com.delta.identity.service.IdentityAttemptLimitService;
import com.delta.identity.service.IdentityVerificationStore;
import com.delta.common.annotation.OpLog;
import com.delta.common.domain.R;
import com.delta.common.exception.BusinessException;
import com.delta.common.security.utils.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.*;

/** User identity verification submission and administrator review. */
/** 区分当前用户实名提交和员工审核入口；核验结果及失败次数由实名服务维护。 */
@RestController
@Import({IdentityApplicationService.class, IdentityDocumentImages.class})
@RequiredArgsConstructor
public class IdentityVerificationController {
    private final IdentityApplicationService applications;
    private final IdentityDocumentImages images;

    private static final Set<String> STATUSES = Set.of("NOT_SUBMITTED", "DRAFT", "PENDING", "APPROVED", "REJECTED");

    private final IdentityVerificationStore store;
    private final IdentityAttemptLimitService attemptLimits;

    public record StatusView(boolean available, String reason, String status, String realName,
                             String idNumberMasked, String reviewNote, String submittedAt, String reviewedAt,
                             boolean hasFrontImage, boolean hasBackImage,
                             boolean autoAvailable, String autoReason) {}
    public record SubmitRequest(@NotBlank @Size(max = 64) String realName,
                                @NotBlank @Pattern(regexp = "[1-9][0-9]{16}[0-9Xx]", message = "请输入有效的18位身份证号码") String idNumber,
                                boolean privacyAccepted) {}
    public record ReviewRequest(boolean approved, @Size(max = 500) String note) {}
    public record AutoVerifyView(boolean matched, String status, String message) {}
    public record LimitRequest(Boolean enabled, Integer maxAttempts, Integer windowHours, Integer lockHours) {}

    private record FeatureAccess(boolean available, String reason) {}

    @GetMapping("/user/identity/status")
    public R<StatusView> status(HttpServletRequest request) {
        FeatureAccess access = access(request);
        if (!access.available()) return R.ok(emptyStatus(access.reason()));
        Long userId = SecurityUtils.getUserId();
        var rows = store.status(userId);
        if (rows.isEmpty()) return R.ok(emptyStatus(""));
        var row = rows.get(0);
        return R.ok(new StatusView(true, "", Objects.toString(value(row, "status"), "NOT_SUBMITTED"),
                Objects.toString(value(row, "real_name"), ""), Objects.toString(value(row, "id_number_masked"), ""),
                Objects.toString(value(row, "review_note"), ""), time(value(row, "submitted_at")), time(value(row, "reviewed_at")),
                number(value(row, "has_front")) > 0, number(value(row, "has_back")) > 0,
                applications.autoAvailable(), applications.autoReason()));
    }

    @GetMapping("/admin/identity-service/limits")
    @PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('system.manage')")
    public R<IdentityAttemptLimitService.Settings> limits(HttpServletRequest request) {
        requireAccess(request);
        return R.ok(attemptLimits.settings());
    }

    @PutMapping("/admin/identity-service/limits")
    @PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('system.manage')")
    @OpLog(module = "identity", operation = "修改实名失败次数限制")
    public R<IdentityAttemptLimitService.Settings> saveLimits(@RequestBody LimitRequest body, HttpServletRequest request) {
        requireAccess(request);
        if (body.enabled() == null || body.maxAttempts() == null || body.windowHours() == null || body.lockHours() == null)
            throw new BusinessException(400, "请完整填写实名失败次数限制");
        return R.ok(attemptLimits.save(body.enabled(), body.maxAttempts(), body.windowHours(), body.lockHours()));
    }

    @PostMapping("/user/identity/image")
    public R<Map<String, Object>> upload(@RequestParam("file") MultipartFile file,
                                         @RequestParam String side,
                                         HttpServletRequest request) throws Exception {
        applications.upload(origin(request), file, side);
        return R.ok(Map.of("side", side, "uploaded", true));
    }

    /** 从当前请求与登录身份读取实名提交上下文，不接受由客户端指定的用户归属。 */
    @PostMapping("/user/identity/submit")
    @OpLog(module = "identity", operation = "提交实名认证资料")
    public R<Void> submit(@Valid @RequestBody SubmitRequest body, HttpServletRequest request) {
        applications.submit(origin(request), body.realName(), body.idNumber(), body.privacyAccepted());
        return R.ok();
    }

    @PostMapping("/user/identity/auto-verify")
    @OpLog(module = "identity", operation = "提交自动二要素实名核验")
    public R<AutoVerifyView> autoVerify(@Valid @RequestBody SubmitRequest body, HttpServletRequest request) {
        applications.autoVerify(origin(request), body.realName(), body.idNumber(), body.privacyAccepted());
        return R.ok(new AutoVerifyView(true, "APPROVED", "实名认证已通过"));
    }

    @GetMapping("/admin/identity/applications")
    @PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('user.manage')")
    public R<List<Map<String, Object>>> list(@RequestParam(required = false) Long taskId, @RequestParam(required = false) String status, HttpServletRequest request) {
        requireAccess(request);
        String normalized = status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
        if (!normalized.isEmpty() && !STATUSES.contains(normalized)) throw new BusinessException(400, "审核状态不正确");
        return R.ok(store.applications(normalized, taskId)
                .stream().map(this::lowerKeys).toList());
    }

    @GetMapping("/admin/identity/applications/{userId}")
    @PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('user.manage')")
    @OpLog(module = "identity", operation = "查看实名认证资料")
    public ResponseEntity<R<Map<String, Object>>> detail(@PathVariable Long userId, HttpServletRequest request) {
        requireAccess(request);
        var rows = store.detail(userId);
        if (rows.isEmpty()) throw new BusinessException(404, "实名认证记录不存在");
        LinkedHashMap<String, Object> result = new LinkedHashMap<>(lowerKeys(rows.get(0)));
        result.put("frontImage", images.dataUrl(result.remove("front_image"), result.get("front_mime")));
        result.put("backImage", images.dataUrl(result.remove("back_image"), result.get("back_mime")));
        result.remove("id_number_hash");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
                .header("Pragma", "no-cache").body(R.ok(result));
    }

    @PutMapping("/admin/identity/applications/{userId}")
    @PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('user.manage')")
    @OpLog(module = "identity", operation = "人工审核实名认证")
    public R<Void> review(@PathVariable Long userId, @Valid @RequestBody ReviewRequest body, HttpServletRequest request) {
        applications.review(origin(request), userId, body.approved(), body.note());
        return R.ok();
    }

    private IdentityApplicationService.RequestOrigin origin(HttpServletRequest request) {
        return new IdentityApplicationService.RequestOrigin(request.getServerName(), request.getHeader("Origin"));
    }

    private FeatureAccess access(HttpServletRequest request) {
        try {
            requireAccess(request);
            return new FeatureAccess(true, "");
        } catch (BusinessException error) {
            return new FeatureAccess(false, error.getMessage());
        }
    }

    private void requireAccess(HttpServletRequest request) {
        applications.requireAccess(origin(request));
    }

    private StatusView emptyStatus(String reason) {
        boolean auto = reason == null || reason.isBlank() ? applications.autoAvailable() : false;
        return new StatusView(reason == null || reason.isBlank(), reason == null ? "" : reason,
                reason == null || reason.isBlank() ? "NOT_SUBMITTED" : "UNAVAILABLE", "", "", "", null, null, false, false,
                auto, auto ? "" : applications.autoReason());
    }

    private Object value(Map<String, Object> row, String key) {
        for (var entry : row.entrySet()) if (entry.getKey().equalsIgnoreCase(key)) return entry.getValue();
        return null;
    }
    private Map<String, Object> lowerKeys(Map<String, Object> row) {
        LinkedHashMap<String, Object> result = new LinkedHashMap<>();
        row.forEach((key, value) -> result.put(key.toLowerCase(Locale.ROOT), value));
        return result;
    }
    private long number(Object value) {
        if (value instanceof Number valueNumber) return valueNumber.longValue();
        if (value instanceof Boolean valueBoolean) return valueBoolean ? 1L : 0L;
        return 0L;
    }
    private String time(Object value) { return value == null ? "" : value.toString(); }

}
