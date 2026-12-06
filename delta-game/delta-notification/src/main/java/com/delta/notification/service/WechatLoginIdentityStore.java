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

    public Long findOwnerByUnionid(String unionid, boolean lock) {
        if (blank(unionid)) return null;
        List<Long> rows = jdbc.queryForList(
                "SELECT user_id FROM wechat_login_identity WHERE unionid=? ORDER BY id ASC LIMIT 1"
                        + (lock ? " FOR UPDATE" : ""),
                Long.class, unionid);
        return rows.isEmpty() ? null : rows.get(0);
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
            revokeLegacyUserLogin(userId, null);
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
        revokeLegacyUserLogin(sourceUserId, openid);
        revokeLegacyUserLogin(targetUserId, null);
        return updated;
    }

    /** 解绑网页登录身份并同步撤销旧表 USER 登录记录，防止重跑 V020 或回切 1.50.0 时复活登录权；不动通知表。 */
    public void deleteAllForUser(Long userId) {
        if (userId == null) return;
        jdbc.update("DELETE FROM wechat_login_identity WHERE user_id=?", userId);
        revokeLegacyUserLogin(userId, null);
    }

    public void deleteIfUserDeleted(String appId, String openid, Long deletedUserId) {
        if (blank(appId) || blank(openid) || deletedUserId == null) return;
        Integer deleted = jdbc.queryForObject(
                "SELECT COUNT(*) FROM `user` WHERE id=? AND deleted=1", Integer.class, deletedUserId);
        if (deleted != null && deleted > 0) {
            jdbc.update(
                    "DELETE FROM wechat_login_identity WHERE app_id=? AND user_id=? AND openid=? AND EXISTS (SELECT 1 FROM `user` WHERE id=? AND deleted=1)",
                    appId, deletedUserId, openid, deletedUserId);
            revokeLegacyUserLogin(deletedUserId, openid);
        }
    }

    private void revokeLegacyUserLogin(Long userId, String openid) {
        if (userId != null) {
            jdbc.update("DELETE FROM wechat_official_binding WHERE user_type='USER' AND user_id=?", userId);
        }
        if (!blank(openid)) {
            jdbc.update("DELETE FROM wechat_official_binding WHERE user_type='USER' AND openid=?", openid);
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
