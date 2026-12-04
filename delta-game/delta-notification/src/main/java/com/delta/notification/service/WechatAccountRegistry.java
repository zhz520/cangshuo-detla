package com.delta.notification.service;

import java.util.*;
import com.delta.common.exception.BusinessException;
import com.delta.common.security.SecretCipher;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import static com.delta.notification.service.WechatAccountTemplateStore.truncate;

/** Persists accounts and encrypted credentials within the tenant transaction; public summaries never contain secrets. */
@RequiredArgsConstructor
final class WechatAccountRegistry {
    private final JdbcTemplate jdbc;
    private final SecretCipher secrets;
    record Account(String id, String name, String appId, String encryptedSecret,
                           String mode, boolean enabled, boolean defaultAccount) {}
    List<Map<String, Object>> accounts() {
        return jdbc.query("SELECT id,name,app_id,account_mode,is_default,enabled,last_checked_at,last_error," +
                                "CASE WHEN app_secret_encrypted IS NULL OR app_secret_encrypted='' THEN 0 ELSE 1 END AS secret_configured " +
                                "FROM wechat_mp_account ORDER BY is_default DESC, created_at ASC",
                (rs, n) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", rs.getString("id"));
                    row.put("name", rs.getString("name"));
                    row.put("appId", rs.getString("app_id"));
                    row.put("mode", rs.getString("account_mode"));
                    row.put("defaultAccount", rs.getInt("is_default") == 1);
                    row.put("enabled", rs.getInt("enabled") == 1);
                    row.put("secretConfigured", rs.getInt("secret_configured") == 1);
                    row.put("lastCheckedAt", rs.getTimestamp("last_checked_at"));
                    row.put("lastError", rs.getString("last_error"));
                    return row;
                });
    }

    // 此入口只维护直连公众号，空白密钥字段保留既有值；开放平台账号必须经扫码授权。
    Map<String, Object> saveAccount(Map<String, Object> body) {
        String id = text(body.get("id"));
        String name = required(body.get("name"), "请填写公众号名称", 80);
        String appId = required(body.get("appId"), "请填写公众号 AppID", 64);
        if (!appId.matches("[A-Za-z0-9_-]{6,64}")) throw new BusinessException(400, "公众号 AppID 格式不正确");
        String mode = "OPEN_PLATFORM".equalsIgnoreCase(text(body.get("mode"))) ? "OPEN_PLATFORM" : "DIRECT";
        boolean makeDefault = bool(body.get("defaultAccount"));
        boolean enabled = body.get("enabled") == null || bool(body.get("enabled"));

        Account existing = id.isBlank() ? null : requireAccount(id);
        if (!id.isBlank() && existing == null) throw new BusinessException(404, "公众号账号不存在");
        if ("OPEN_PLATFORM".equals(mode) || (existing != null && "OPEN_PLATFORM".equals(existing.mode())))
            throw new BusinessException(400, "开放平台公众号只能通过微信扫码授权，请勿手动填写");
        String newSecret = text(body.get("appSecret"));
        if (newSecret.length() > 256) throw new BusinessException(400, "公众号 AppSecret 过长");
        if (newSecret.isBlank() && (existing == null || existing.encryptedSecret().isBlank()) && "DIRECT".equals(mode))
            throw new BusinessException(400, "直连模式必须填写公众号 AppSecret");

        String encryptedSecret = newSecret.isBlank() ? (existing == null ? "" : existing.encryptedSecret()) : secrets.encrypt(newSecret);
        String callbackToken = text(body.get("callbackToken"));
        String aesKey = text(body.get("aesKey"));
        String encryptedCallbackToken = callbackToken.isBlank()
                ? (existing == null ? "" : jdbc.queryForObject("SELECT callback_token_encrypted FROM wechat_mp_account WHERE id=?", String.class, existing.id()))
                : secrets.encrypt(callbackToken);
        String encryptedAesKey = aesKey.isBlank()
                ? (existing == null ? "" : jdbc.queryForObject("SELECT aes_key_encrypted FROM wechat_mp_account WHERE id=?", String.class, existing.id()))
                : secrets.encrypt(aesKey);

        try {
            if (existing == null) {
                Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM wechat_mp_account", Integer.class);
                boolean first = count == null || count == 0;
                String generatedId = UUID.randomUUID().toString();
                if (makeDefault || first) jdbc.update("UPDATE wechat_mp_account SET is_default=0");
                jdbc.update("INSERT INTO wechat_mp_account(id,name,app_id,app_secret_encrypted,callback_token_encrypted," +
                                "aes_key_encrypted,account_mode,is_default,enabled) VALUES(?,?,?,?,?,?,?,?,?)",
                        generatedId, name, appId, encryptedSecret, encryptedCallbackToken, encryptedAesKey, mode,
                        makeDefault || first ? 1 : 0, enabled ? 1 : 0);
                return accountSummary(generatedId);
            }
            if (makeDefault) jdbc.update("UPDATE wechat_mp_account SET is_default=0");
            jdbc.update("UPDATE wechat_mp_account SET name=?,app_id=?,app_secret_encrypted=?,callback_token_encrypted=?," +
                            "aes_key_encrypted=?,account_mode=?,is_default=?,enabled=?,last_error=NULL WHERE id=?",
                    name, appId, encryptedSecret, encryptedCallbackToken, encryptedAesKey, mode,
                    makeDefault ? 1 : existing.defaultAccount() ? 1 : 0, enabled ? 1 : 0, existing.id());
            return accountSummary(existing.id());
        } catch (DuplicateKeyException error) {
            throw new BusinessException(409, "该公众号 AppID 已登记");
        }
    }

    Map<String, Object> importAuthorizedAccount(String appId, String name) {
        if (appId == null || !appId.matches("wx[A-Za-z0-9]{16}"))
            throw new BusinessException(502, "授权中心公众号 AppID 无效");
        String id = UUID.randomUUID().toString();
        String display = truncate(name,80);
        jdbc.update("INSERT INTO wechat_mp_account(id,name,app_id,account_mode,is_default,enabled) " +
                "VALUES(?,?,?,'OPEN_PLATFORM',0,1) ON DUPLICATE KEY UPDATE " +
                "name=CASE WHEN account_mode='OPEN_PLATFORM' THEN VALUES(name) ELSE name END," +
                "enabled=CASE WHEN account_mode='OPEN_PLATFORM' THEN 1 ELSE enabled END," +
                "last_error=CASE WHEN account_mode='OPEN_PLATFORM' THEN NULL ELSE last_error END", id,
                display == null || display.isBlank() ? appId : display, appId);
        // If this AppID already uses direct credentials, preserve settings and
        // subscriber identity. An existing binding must never silently switch.
        return accounts().stream().filter(row -> appId.equals(row.get("appId"))).findFirst()
                .orElseThrow(() -> new BusinessException(502, "公众号授权未保存，请重试"));
    }

    void deleteAccount(String id) {
        Account account = requireAccount(id);
        if (account == null) throw new BusinessException(404, "公众号账号不存在");
        jdbc.update("DELETE FROM wechat_mp_template WHERE account_id=?", id);
        jdbc.update("DELETE FROM wechat_mp_template_catalog WHERE account_id=?", id);
        jdbc.update("DELETE FROM wechat_mp_display_preference WHERE account_id=?",id);
        jdbc.update("DELETE FROM wechat_mp_account WHERE id=?", id);
        if (account.defaultAccount()) {
            List<String> candidates = jdbc.queryForList("SELECT id FROM wechat_mp_account WHERE account_mode='DIRECT' AND enabled=1 ORDER BY created_at ASC LIMIT 1", String.class);
            if (!candidates.isEmpty()) jdbc.update("UPDATE wechat_mp_account SET is_default=1 WHERE id=?", candidates.get(0));
        }
    }

    Map<String, Object> accountSummary(String id) {
        return accounts().stream().filter(row -> id.equals(row.get("id"))).findFirst()
                .orElseThrow(() -> new BusinessException(404, "公众号账号不存在"));
    }

    /** Local operator preference only. Not a WeChat API write or acknowledgement. */
    Account defaultAccount() {
        List<Account> rows = jdbc.query("SELECT id,name,app_id,app_secret_encrypted,account_mode,enabled,is_default " +
                        "FROM wechat_mp_account WHERE enabled=1 AND account_mode='DIRECT' ORDER BY is_default DESC, created_at ASC LIMIT 1",
                (rs, n) -> new Account(rs.getString("id"), rs.getString("name"), rs.getString("app_id"),
                        Objects.toString(rs.getString("app_secret_encrypted"), ""), rs.getString("account_mode"),
                        rs.getInt("enabled") == 1, rs.getInt("is_default") == 1));
        return rows.isEmpty() ? null : rows.get(0);
    }

    Account requireAccount(String id) {
        if (id == null || id.isBlank()) return null;
        List<Account> rows = jdbc.query("SELECT id,name,app_id,app_secret_encrypted,account_mode,enabled,is_default " +
                        "FROM wechat_mp_account WHERE id=?",
                (rs, n) -> new Account(rs.getString("id"), rs.getString("name"), rs.getString("app_id"),
                        Objects.toString(rs.getString("app_secret_encrypted"), ""), rs.getString("account_mode"),
                        rs.getInt("enabled") == 1, rs.getInt("is_default") == 1), id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    static String required(Object value, String message, int max) {
        String result = text(value);
        if (result.isBlank()) throw new BusinessException(400, message);
        if (result.length() > max) throw new BusinessException(400, message);
        return result;
    }

    static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    static boolean bool(Object value) {
        if (value instanceof Boolean bool) return bool;
        if (value instanceof Number number) return number.intValue() != 0;
        return "true".equalsIgnoreCase(text(value)) || "1".equals(text(value));
    }

}
