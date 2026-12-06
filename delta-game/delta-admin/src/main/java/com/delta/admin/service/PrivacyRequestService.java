package com.delta.admin.service;

import com.alibaba.fastjson2.JSON;
import com.delta.common.exception.BusinessException;
import com.delta.message.service.SystemNotificationService;
import com.delta.system.entity.OperationLog;
import com.delta.system.service.OperationLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** User privacy requests, account deletion and identity-erasure review workflow. */
@Service
@RequiredArgsConstructor
public class PrivacyRequestService {
    private final JdbcTemplate jdbc;
    private final UserManagementService management;
    private final SystemNotificationService notifications;
    @Autowired(required = false)
    private OperationLogService operationLogs;

    public record RequestView(String id, String kind, String status, String note,
                              @com.fasterxml.jackson.annotation.JsonProperty("review_note") String reviewNote,
                              @com.fasterxml.jackson.annotation.JsonProperty("created_at") LocalDateTime createdAt,
                              @com.fasterxml.jackson.annotation.JsonProperty("reviewed_at") LocalDateTime reviewedAt) {}

    public record ClosureCheck(boolean eligible, List<String> blockers, boolean hasIdentity, boolean hasPendingRequest) {}

    public List<RequestView> mine(Long userId) {
        return jdbc.query("""
                SELECT id,kind,status,note,review_note,created_at,reviewed_at
                FROM privacy_request WHERE user_id=? ORDER BY created_at DESC LIMIT 30
                """, (row, index) -> new RequestView(row.getString("id"), row.getString("kind"), row.getString("status"),
                row.getString("note"), row.getString("review_note"), row.getObject("created_at", LocalDateTime.class),
                row.getObject("reviewed_at", LocalDateTime.class)), userId);
    }

    public ClosureCheck closureCheck(Long userId) {
        List<String> blockers = management.closureBlockers(userId);
        boolean hasIdentity = hasIdentityRecord(userId);
        Long pending = jdbc.queryForObject("SELECT COUNT(*) FROM privacy_request WHERE user_id=? AND status='PENDING'", Long.class, userId);
        return new ClosureCheck(blockers.isEmpty(), blockers, hasIdentity, pending != null && pending > 0);
    }

    private boolean hasIdentityRecord(Long userId) {
        Long idCount = jdbc.queryForObject("SELECT COUNT(*) FROM identity_verification WHERE user_id=?", Long.class, userId);
        if (idCount != null && idCount > 0) return true;
        var users = jdbc.queryForList("SELECT openid FROM `user` WHERE id=?", userId);
        if (users.isEmpty() || users.get(0).get("openid") == null) return false;
        Long playerRealName = jdbc.queryForObject(
                "SELECT COUNT(*) FROM player WHERE openid=? AND real_name IS NOT NULL AND real_name<>''",
                Long.class, users.get(0).get("openid"));
        return playerRealName != null && playerRealName > 0;
    }

    // 按用户加锁，前置核验资格；同一用户已有待处理的隐私申请时，不再创建第二条。
    @Transactional(rollbackFor = Exception.class)
    public void request(Long userId, String kind, String note) {
        jdbc.queryForList("SELECT id FROM `user` WHERE id=? FOR UPDATE", userId);
        if (jdbc.queryForObject("SELECT COUNT(*) FROM privacy_request WHERE user_id=? AND status='PENDING'", Long.class, userId) > 0)
            throw new BusinessException(409, "已有待处理申请，请先等待审核或撤回原申请");
        if ("CLOSE_ACCOUNT".equals(kind)) {
            List<String> blockers = management.closureBlockers(userId);
            if (!blockers.isEmpty()) throw new BusinessException(409, blockers.get(0));
        }
        String trimmedNote = note == null ? "" : note.trim();
        jdbc.update("INSERT INTO privacy_request(id,user_id,kind,status,note) VALUES (?,?,?,'PENDING',?)",
                UUID.randomUUID().toString(), userId, kind, trimmedNote);
    }

    /** 允许用户本人撤回尚未审核的待处理申请，完成自助闭环。 */
    @Transactional(rollbackFor = Exception.class)
    public void cancel(Long userId, String id) {
        var rows = jdbc.queryForList("SELECT id,user_id,status FROM privacy_request WHERE id=? FOR UPDATE", id);
        if (rows.isEmpty()) throw new BusinessException(404, "申请记录不存在");
        var row = rows.get(0);
        long ownerId = ((Number) row.get("user_id")).longValue();
        if (ownerId != userId) throw new BusinessException(403, "无权操作他人申请");
        if (!"PENDING".equals(row.get("status"))) throw new BusinessException(409, "仅待审核的申请可以撤回");
        jdbc.update("UPDATE privacy_request SET status='CANCELLED',review_note='用户主动撤回',reviewed_at=CURRENT_TIMESTAMP WHERE id=?", id);
    }

    public List<Map<String, Object>> list(String taskId) {
        return list(taskId, null, null, null);
    }

    public List<Map<String, Object>> list(String taskId, String status, String kind, String keyword) {
        String st = status == null || status.isBlank() ? null : status.trim();
        String kd = kind == null || kind.isBlank() ? null : kind.trim();
        String kw = keyword == null || keyword.isBlank() ? null : "%" + keyword.trim() + "%";
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT r.*, u.nickname, u.phone, u.deleted AS user_deleted
                FROM privacy_request r
                LEFT JOIN `user` u ON u.id=r.user_id
                WHERE (? IS NULL OR r.id=?)
                  AND (? IS NULL OR r.status=?)
                  AND (? IS NULL OR r.kind=?)
                  AND (? IS NULL OR CONCAT('', r.user_id) LIKE ? OR COALESCE(u.nickname,'') LIKE ? OR COALESCE(u.phone,'') LIKE ?)
                ORDER BY CASE WHEN r.status='PENDING' THEN 0 ELSE 1 END, r.created_at DESC
                LIMIT 300
                """, taskId, taskId, st, st, kd, kd, kw, kw, kw, kw);
        for (Map<String, Object> row : rows) {
            Long uid = row.get("user_id") instanceof Number n ? n.longValue() : null;
            enrichWallet(row, uid);
            if ("PENDING".equals(row.get("status")) && "CLOSE_ACCOUNT".equals(row.get("kind")) && uid != null) {
                row.put("blockers", management.closureBlockers(uid));
            } else {
                row.put("blockers", List.of());
            }
        }
        return rows;
    }

    private void enrichWallet(Map<String, Object> row, Long userId) {
        row.put("wallet_balance", java.math.BigDecimal.ZERO);
        row.put("frozen_balance", java.math.BigDecimal.ZERO);
        if (userId == null) return;
        try {
            var wallets = jdbc.queryForList("SELECT COALESCE(balance,0) AS balance, COALESCE(frozen_amount,0) AS frozen_amount FROM wallet WHERE user_id=?", userId);
            if (!wallets.isEmpty()) {
                row.put("wallet_balance", wallets.get(0).get("balance"));
                row.put("frozen_balance", wallets.get(0).get("frozen_amount"));
            }
        } catch (org.springframework.jdbc.BadSqlGrammarException ignored) {}
    }

    private void safeUpdate(String sql, Object... args) {
        try {
            jdbc.update(sql, args);
        } catch (org.springframework.jdbc.BadSqlGrammarException ignored) {}
    }

    // 仅处理待审申请；注销复用账号归档的资金、押金与订单校验，清理身份资料与绑定并记录结构化审计后写审核结果。
    @Transactional(rollbackFor = Exception.class)
    public void review(String id, boolean approved, String note, Long reviewerId) {
        var requests = jdbc.queryForList("SELECT * FROM privacy_request WHERE id=? FOR UPDATE", id);
        if (requests.isEmpty() || !"PENDING".equals(requests.get(0).get("status"))) throw new BusinessException(409, "申请不存在或已处理");
        var row = requests.get(0);
        long userId = ((Number) row.get("user_id")).longValue();
        String kind = String.valueOf(row.get("kind"));
        if (approved) {
            var users = jdbc.queryForList("SELECT openid,deleted FROM `user` WHERE id=? FOR UPDATE", userId);
            if (users.isEmpty()) throw new BusinessException(404, "账号不存在");
            String openid = (String) users.get(0).get("openid");
            boolean alreadyDeleted = users.get(0).get("deleted") instanceof Number d && d.intValue() != 0;
            jdbc.update("DELETE FROM identity_verification WHERE user_id=?", userId);
            if ("CLOSE_ACCOUNT".equals(kind)) {
                if (!alreadyDeleted) {
                    management.delete(userId);
                }
                if (openid != null && !openid.isBlank()) {
                    safeUpdate("UPDATE player_homepage_revision SET payload='{}' WHERE player_id IN (SELECT id FROM player WHERE openid=? OR openid LIKE 'closed:player:%')", openid);
                    safeUpdate("UPDATE player SET real_name='' WHERE openid=?", openid);
                }
                jdbc.update("UPDATE `user` SET phone='',openid=?,nickname='已注销用户',avatar='',password=NULL,auth_version=COALESCE(auth_version,0)+1 WHERE id=?", "closed:" + userId, userId);
                safeUpdate("UPDATE `user` SET bio=NULL,public_show_reviews=0,public_show_follows=0,manual_membership_level_id=NULL WHERE id=?", userId);
                safeUpdate("DELETE FROM wechat_official_binding WHERE user_type='USER' AND user_id=?", userId);
                safeUpdate("DELETE FROM wechat_notice_recipient WHERE user_type='USER' AND user_id=?", userId);
            } else {
                if (openid != null && !openid.isBlank()) {
                    jdbc.update("UPDATE player SET real_name='' WHERE openid=?", openid);
                }
            }
        }
        String finalStatus = approved ? "APPROVED" : "REJECTED";
        jdbc.update("UPDATE privacy_request SET status=?,review_note=?,reviewer_id=?,reviewed_at=CURRENT_TIMESTAMP WHERE id=?",
                finalStatus, note, reviewerId, id);
        writeAuditLog(id, userId, kind, finalStatus, note, reviewerId);
        if (!approved || !"CLOSE_ACCOUNT".equals(kind)) {
            notifications.send("USER", userId, "隐私申请已处理", "请在隐私与注销页面查看审核结果。", "PRIVACY_REQUEST", null);
        }
    }

    private void writeAuditLog(String requestId, long userId, String kind, String status, String reviewNote, Long reviewerId) {
        if (operationLogs == null) return;
        OperationLog log = new OperationLog();
        log.setModule("privacy");
        log.setOperation("CLOSE_ACCOUNT".equals(kind) ? "审核注销账号申请" : "审核删除实名资料申请");
        log.setOperatorType("ADMIN");
        log.setOperatorId(reviewerId);
        log.setTargetType("user");
        log.setTargetId(userId);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("requestId", requestId);
        detail.put("kind", kind);
        detail.put("status", status);
        detail.put("reviewNote", reviewNote == null ? "" : reviewNote);
        log.setDetail(JSON.toJSONString(detail));
        log.setCreatedAt(LocalDateTime.now());
        operationLogs.save(log);
    }
}
