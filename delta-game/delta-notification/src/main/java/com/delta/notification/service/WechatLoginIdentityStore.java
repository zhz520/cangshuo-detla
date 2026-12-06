package com.delta.notification.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/** 微信登录身份独立仓储（wechat_login_identity），与公众号模板通知收件人表彻底隔离。 */
@Component
@RequiredArgsConstructor
public class WechatLoginIdentityStore {
    private final JdbcTemplate jdbc;

    public Long findOwner(String appId, String openid, boolean lock) {
        if (blank(appId) || blank(openid)) return null;
        List<Long> rows = jdbc.queryForList(
                "SELECT user_id FROM wechat_login_identity WHERE app_id=? AND openid=?" + (lock ? " FOR UPDATE" : ""),
                Long.class, appId, openid);
        return rows.isEmpty() ? null : rows.get(0);
    }

    String legacyPhoneGuard(String appId, String openid) {
        var values = jdbc.queryForList("SELECT legacy_phone_guard FROM wechat_login_identity WHERE app_id=? AND openid=?", String.class, appId, openid);
        return values.isEmpty() ? null : values.get(0);
    }

    static String phoneGuard(Long id, String openid, String phone) {
        if (phone == null || !phone.matches("1[0-9]{10}")) return "";
        var bytes = (id + ":" + openid + ":" + phone).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    boolean acceptPhoneGuard(String appId, Long id, String openid, String guard) {
        return jdbc.update("UPDATE wechat_login_identity SET legacy_phone_guard=NULL WHERE app_id=? AND user_id=? AND openid=? AND legacy_phone_guard=?",
                appId, id, openid, guard) == 1;
    }

    public String findOpenid(String appId, Long userId, boolean lock) {
        if (blank(appId) || userId == null) return "";
        List<String> rows = jdbc.queryForList(
                "SELECT openid FROM wechat_login_identity WHERE app_id=? AND user_id=?" + (lock ? " FOR UPDATE" : ""),
                String.class, appId, userId);
        return rows.isEmpty() ? "" : rows.get(0);
    }

    public boolean hasAny(Long userId) {
        if (userId == null) return false;
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM wechat_login_identity WHERE user_id=?", Integer.class, userId);
        return count != null && count > 0;
    }

    public void save(String appId, Long userId, String openid, String unionid, boolean replaceUserBinding) {
        if (replaceUserBinding) {
            jdbc.update("DELETE FROM wechat_login_identity WHERE app_id=? AND user_id=?", appId, userId);
            revokeOfficialAppLogin(appId, userId);
        }
        jdbc.update(
                "INSERT INTO wechat_login_identity(app_id, user_id, openid, unionid) VALUES(?, ?, ?, ?)",
                appId, userId, openid, blank(unionid) ? null : unionid.trim());
    }

    public void updateUnionidIfBlank(String appId, String openid, String unionid) {
        if (blank(appId) || blank(openid) || blank(unionid)) return;
        jdbc.update(
                "UPDATE wechat_login_identity SET unionid=? WHERE app_id=? AND openid=? AND (unionid IS NULL OR unionid='')",
                unionid.trim(), appId, openid);
    }

    public int transfer(String appId, Long sourceUserId, Long targetUserId, String openid, String unionid) {
        jdbc.update("DELETE FROM wechat_login_identity WHERE app_id=? AND user_id=?", appId, targetUserId);
        int updated = jdbc.update(
                "UPDATE wechat_login_identity SET user_id=?, unionid=COALESCE(NULLIF(?, ''), unionid) WHERE app_id=? AND user_id=? AND openid=?",
                targetUserId, blank(unionid) ? "" : unionid.trim(), appId, sourceUserId, openid);
        if (updated == 1) {
            revokeOfficialAppLogin(appId, sourceUserId);
            revokeOfficialAppLogin(appId, targetUserId);
        }
        return updated;
    }

    /** 解绑网页登录身份并同步撤销旧表 USER 登录记录，防止重跑 V020 或回切 1.50.0 时复活登录权；不动通知表。 */
    public void deleteAllForUser(Long userId) {
        if (userId == null) return;
        jdbc.update("DELETE FROM wechat_login_identity WHERE user_id=?", userId);
        jdbc.update("DELETE FROM wechat_official_binding WHERE user_type='USER' AND user_id=?", userId);
    }

    public void deleteIfUserDeleted(String appId, String openid, Long deletedUserId) {
        if (blank(appId) || blank(openid) || deletedUserId == null) return;
        Integer deleted = jdbc.queryForObject(
                "SELECT COUNT(*) FROM `user` WHERE id=? AND deleted=1", Integer.class, deletedUserId);
        if (deleted != null && deleted > 0) {
            jdbc.update(
                    "DELETE FROM wechat_login_identity WHERE app_id=? AND user_id=? AND openid=? AND EXISTS (SELECT 1 FROM `user` WHERE id=? AND deleted=1)",
                    appId, deletedUserId, openid, deletedUserId);
            revokeOfficialAppLogin(appId, deletedUserId);
        }
    }

    // The 1.50 USER row represents only the legacy official app, never an OPEN_WEB identity.
    private void revokeOfficialAppLogin(String appId, Long userId) {
        jdbc.update("DELETE FROM wechat_official_binding WHERE user_type='USER' AND user_id=? "
                + "AND EXISTS (SELECT 1 FROM sys_config WHERE config_key='wechat.official.app_id' AND TRIM(config_value)=?)",
                userId, appId);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
