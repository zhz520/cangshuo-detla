package com.delta.notification.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;

/** Tenant-routed storage only. No credential access, network requests, or cross-account fallback.
 * Catalog replacement runs inside WechatAccountService's existing public sync transaction. */
final class WechatAccountTemplateStore {
    private final JdbcTemplate jdbc;
    WechatAccountTemplateStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    List<Map<String, Object>> catalog(String accountId) {
        return jdbc.query("SELECT c.template_id,c.title,c.content,c.primary_industry,c.deputy_industry,c.synced_at,p.field_key " +
                                "FROM wechat_mp_template_catalog c LEFT JOIN wechat_mp_display_preference p ON p.account_id=c.account_id AND p.template_id=c.template_id WHERE c.account_id=? ORDER BY c.title,c.template_id",
                (rs, n) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("templateId", rs.getString("template_id"));
                    row.put("title", rs.getString("title"));
                    row.put("content", rs.getString("content"));
                    row.put("primaryIndustry", rs.getString("primary_industry"));
                    row.put("deputyIndustry", rs.getString("deputy_industry"));
                    row.put("priorityDisplayOverride", Objects.toString(rs.getString("field_key"),""));
                    row.put("syncedAt", rs.getTimestamp("synced_at"));
                    return row;
                }, accountId);
    }

    void replaceCatalog(String accountId, JSONArray items) {
        jdbc.update("DELETE FROM wechat_mp_template_catalog WHERE account_id=?", accountId);
        if (items != null) for (Object raw : items) {
            JSONObject item = raw instanceof JSONObject object ? object : JSON.parseObject(JSON.toJSONString(raw));
            String templateId = item.getString("template_id");
            if (templateId == null || templateId.isBlank() || templateId.length() > 128) continue;
            jdbc.update("INSERT INTO wechat_mp_template_catalog(account_id,template_id,title,content,primary_industry,deputy_industry) " +
                            "VALUES(?,?,?,?,?,?)", accountId, templateId,
                    truncate(item.getString("title"), 160), item.getString("content"),
                    truncate(item.getString("primary_industry"), 80), truncate(item.getString("deputy_industry"), 80));
        }
        jdbc.update("UPDATE wechat_mp_account SET last_checked_at=CURRENT_TIMESTAMP,last_error=NULL WHERE id=?", accountId);
    }

    JSONObject sendableFor(String accountId, String role, String scenario) {
        List<JSONObject> templates = jdbc.query("SELECT t.template_id,t.fields_json,t.url,t.miniprogram_json,a.account_mode,c.content " +
                        notificationTemplates() + " AND t.scenario=? AND (t.scenario='staff_approved' OR (" +
                        "(c.title IS NULL OR c.title<>'人员录入审批通过提醒') AND NOT EXISTS " +
                        "(SELECT 1 FROM wechat_mp_template approval WHERE approval.account_id=t.account_id " +
                        "AND approval.scenario='staff_approved' AND approval.template_id=t.template_id)))",
                (rs, n) -> sendableTemplate(rs.getString("account_mode"),rs.getString("content"),rs.getString("fields_json"))
                        ? templateRow(rs.getString("template_id"), rs.getString("fields_json"),
                                rs.getString("url"), rs.getString("miniprogram_json"))
                        : null,
                accountId, role, scenario);
        return templates.isEmpty() ? null : templates.get(0);
    }

    Set<String> configuredScenarios(String accountId, String role) {
        Set<String> configured = new HashSet<>();
        jdbc.query("SELECT t.scenario,t.fields_json,a.account_mode,c.content " + notificationTemplates(),
                rs -> {
                    if (sendableTemplate(rs.getString("account_mode"),rs.getString("content"),rs.getString("fields_json")))
                        configured.add(rs.getString("scenario"));
                }, accountId, role);
        return configured;
    }

    // Match the operator readiness view: a stale managed mapping may no longer belong to this catalog.
    private static String notificationTemplates() {
        return "FROM wechat_mp_template t JOIN wechat_mp_account a ON a.id=t.account_id " +
                "LEFT JOIN wechat_mp_template_catalog c ON c.account_id=t.account_id AND c.template_id=t.template_id " +
                "WHERE t.account_id=? AND t.role=? AND t.enabled=1 AND a.enabled=1 AND " +
                "(a.account_mode='DIRECT' OR c.template_id IS NOT NULL)";
    }

    private static boolean sendableTemplate(String mode, String content, String fields) {
        return ("DIRECT".equals(mode) && content == null) || WechatProvisioningScheme.validExistingFields(content, fields);
    }

    Map<String, JSONObject> mappings(String accountId) {
        Map<String, JSONObject> result = new HashMap<>();
        jdbc.query("SELECT role,scenario,template_id,fields_json,url,miniprogram_json,enabled,source FROM wechat_mp_template WHERE account_id=?",
                rs -> {
                    JSONObject row = templateRow(rs.getString("template_id"), rs.getString("fields_json"),
                            rs.getString("url"), rs.getString("miniprogram_json"));
                    row.put("enabled", rs.getBoolean("enabled"));
                    row.put("autoManaged","AUTO_SEMANTIC".equals(rs.getString("source")));
                    result.put(rs.getString("role") + ":" + rs.getString("scenario"), row);
                }, accountId);
        return result;
    }

    private JSONObject templateRow(String templateId, String fieldsJson, String url, String miniprogramJson) {
        JSONObject template = new JSONObject();
        template.put("templateId", templateId);
        template.put("fields", JSON.parseObject(fieldsJson));
        if (url != null && !url.isBlank()) template.put("url", url);
        if (miniprogramJson != null && !miniprogramJson.isBlank()) template.put("miniprogram", JSON.parseObject(miniprogramJson));
        return template;
    }

    static String truncate(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }

}
