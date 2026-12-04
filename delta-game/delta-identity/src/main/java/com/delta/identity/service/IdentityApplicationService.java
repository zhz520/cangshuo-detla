package com.delta.identity.service;

import com.delta.platform.PlatformService;
import com.delta.common.exception.BusinessException;
import com.delta.common.security.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.stereotype.Service;

/** 处理当前用户实名资料、自动核验和员工审核；入口复核实例实名能力和请求来源。 */
@Service
@RequiredArgsConstructor
public class IdentityApplicationService {
    private static final String FEATURE = "identity_verification";
    private static final String PRIVACY_VERSION = "2026-11-02";
    private static final int[] ID_WEIGHTS = {7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2};
    private static final char[] ID_CHECK_CODES = {'1', '0', 'X', '9', '8', '7', '6', '5', '4', '3', '2'};

    private final IdentityVerificationStore store;
    private final PlatformService platform;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final com.delta.common.security.service.RateLimitService limits;
    private final com.delta.system.service.SysConfigService configs;
    private final IdentityBillingClient identityBilling;
    private final IdentityAttemptLimitService attemptLimits;
    private final IdentityDocumentImages images;

    @Value("${identity.hash-pepper}")
    private String hashPepper;

    public record RequestOrigin(String serverName, String origin) {}

    public void requireAccess(RequestOrigin request) {
        platform.requireFeature(FEATURE, request.serverName());
        String origin = request.origin();
        if (origin == null || origin.isBlank()) return;
        try {
            var uri = URI.create(origin);
            if (!Set.of("http", "https").contains(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null)
                throw new IllegalArgumentException();
            platform.requireFeature(FEATURE, uri.getHost());
        } catch (IllegalArgumentException error) {
            throw new BusinessException(403, "请求来源未获得实名认证模块授权");
        }
    }

    private boolean autoEnabled() {
        return "true".equalsIgnoreCase(configs.getConfigValue("identity.auto.enabled", "false"));
    }

    public boolean autoAvailable() {
        return autoEnabled() && identityBilling.configured();
    }

    public String autoReason() {
        if (!autoEnabled()) return "当前使用人工证件审核";
        return identityBilling.configured() ? "" : "自动实名核验通道尚未配置";
    }

    @Transactional(rollbackFor = Exception.class)
    public void upload(RequestOrigin origin, MultipartFile file, String side) throws Exception {
        requireAccess(origin);
        if (!Set.of("front", "back").contains(side)) throw new BusinessException(400, "证件照片类型不正确");
        Long userId = SecurityUtils.getUserId();
        limits.check("identity-upload:" + userId, 12, 60);
        var current = store.lockStatus(userId);
        if (!current.isEmpty() && Set.of("PENDING", "APPROVED").contains(value(current.get(0), "status")))
            throw new BusinessException(409, "当前实名资料正在审核或已通过，不能重新上传");
        var image = images.encode(file);
        store.saveImage(userId, side, image.base64(), image.mimeType());
    }

    @Transactional(rollbackFor = Exception.class)
    public void submit(RequestOrigin origin, String name, String documentNumber, boolean privacyAccepted) {
        requireAccess(origin);
        if (!privacyAccepted) throw new BusinessException(400, "请先阅读并同意实名认证隐私说明");
        String realName = name.trim();
        if (!realName.matches("[\\p{IsHan}A-Za-z·. ]{2,32}")) throw new BusinessException(400, "真实姓名格式不正确");
        String idNumber = validateIdNumber(documentNumber);
        Long userId = SecurityUtils.getUserId();
        var rows = store.lockStatusAndImages(userId);
        if (rows.isEmpty()) throw new BusinessException(409, "请先上传证件照片");
        var row = rows.get(0);
        String currentStatus = Objects.toString(value(row, "status"), "DRAFT");
        if ("PENDING".equals(currentStatus)) throw new BusinessException(409, "实名资料正在审核，请勿重复提交");
        if ("APPROVED".equals(currentStatus)) throw new BusinessException(409, "实名认证已通过，无需重复提交");
        if (value(row, "front_image") == null || value(row, "back_image") == null) throw new BusinessException(409, "请完整上传身份证人像面和国徽面");
        String idHash = hash(idNumber);
        var duplicate = store.findByHash(idHash, userId);
        if (!duplicate.isEmpty()) throw new BusinessException(409, "该证件号码已绑定其他账号，请联系管理员");
        try {
            store.submit(userId, realName, idHash, maskId(idNumber), PRIVACY_VERSION);
        } catch (DuplicateKeyException error) {
            throw new BusinessException(409, "该证件号码已绑定其他账号，请联系管理员");
        }
    }

    /** 核对隐私同意及核验能力，并用独立事务维护用户失败次数；通过后才保存实名结果。 */
    @Transactional(rollbackFor = Exception.class)
    public void autoVerify(RequestOrigin origin, String name, String documentNumber, boolean privacyAccepted) {
        requireAccess(origin);
        if (!autoEnabled()) throw new BusinessException(403, "自动实名核验尚未启用");
        if (!identityBilling.configured()) throw new BusinessException(503, "实名核验计费通道尚未配置");
        if (!privacyAccepted) throw new BusinessException(400, "请先阅读并同意实名认证隐私说明");
        String realName = name.trim();
        if (!realName.matches("[\\p{IsHan}A-Za-z·. ]{2,32}")) throw new BusinessException(400, "真实姓名格式不正确");
        String idNumber = validateIdNumber(documentNumber);
        Long userId = SecurityUtils.getUserId();
        limits.check("identity-auto:" + userId, 10, 3600);
        attemptLimits.ensureAllowed(userId);
        String idHash = hash(idNumber);
        var duplicate = store.findByHash(idHash, userId);
        if (!duplicate.isEmpty()) throw new BusinessException(409, "该证件号码已绑定其他账号，请联系管理员");
        // Do not hold a row lock while the authority call runs: a mismatch is
        // recorded in a separate transaction so the failure counter survives
        // the 422 response.
        var existing = store.statusOnly(userId);
        if (!existing.isEmpty() && Set.of("PENDING", "APPROVED").contains(String.valueOf(value(existing.get(0), "status"))))
            throw new BusinessException(409, "实名资料正在审核或已通过，请勿重复提交");

        // Authority idempotency keys are limited to 64 characters; keep a stable
        // user+identity digest so retries cannot be charged twice.
        String requestKey = "identity-" + hash(userId + ":" + realName + ":" + idNumber).substring(0, 48);
        IdentityBillingClient.Result result = identityBilling.verify(realName, idNumber, requestKey);
        if (!result.matched()) {
            attemptLimits.recordFailure(userId);
            throw new BusinessException(422, "姓名与证件号码不一致，请核对后重试");
        }
        attemptLimits.reset(userId);

        try {
            if (existing.isEmpty()) store.insertApproved(userId, realName, idHash, maskId(idNumber), PRIVACY_VERSION);
            else store.updateApproved(userId, realName, idHash, maskId(idNumber), PRIVACY_VERSION);
        } catch (DuplicateKeyException error) {
            throw new BusinessException(409, "该证件号码已绑定其他账号，请联系管理员");
        }
        events.publishEvent(new com.delta.common.event.BusinessEvent(this, "IDENTITY_REVIEWED", "USER", userId, null,
                "实名认证已通过。"));
    }

    @Transactional(rollbackFor = Exception.class)
    public void review(RequestOrigin origin, Long userId, boolean approved, String note) {
        requireAccess(origin);
        if (!approved && (note == null || note.isBlank())) throw new BusinessException(400, "驳回时必须填写原因");
        var rows = store.lockStatus(userId);
        if (rows.isEmpty() || !"PENDING".equals(value(rows.get(0), "status"))) throw new BusinessException(409, "申请不存在或已处理");
        store.review(userId, approved, Objects.toString(note, ""), SecurityUtils.getUserId());
        events.publishEvent(new com.delta.common.event.BusinessEvent(this, "IDENTITY_REVIEWED", "USER", userId, null,
                approved ? "实名认证已通过。" : "实名认证未通过，请在实名认证页面查看原因。"));
    }

    private Object value(Map<String, Object> row, String key) {
        for (var entry : row.entrySet()) if (entry.getKey().equalsIgnoreCase(key)) return entry.getValue();
        return null;
    }

    private String validateIdNumber(String value) {
        String id = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        if (!id.matches("[1-9][0-9]{16}[0-9X]")) throw new BusinessException(400, "请输入有效的18位身份证号码");
        int sum = 0;
        for (int i = 0; i < 17; i++) sum += (id.charAt(i) - '0') * ID_WEIGHTS[i];
        if (id.charAt(17) != ID_CHECK_CODES[sum % 11]) throw new BusinessException(400, "身份证号码校验失败");
        return id;
    }

    private String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((hashPepper + ":" + value).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    private String maskId(String id) { return id.substring(0, 3) + "***********" + id.substring(14); }
}
