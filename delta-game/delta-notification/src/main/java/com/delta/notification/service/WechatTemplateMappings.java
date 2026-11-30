package com.delta.notification.service;

import java.net.URI;
import java.util.*;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.delta.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import static com.delta.notification.service.WechatAccountRegistry.*;
import static com.delta.notification.service.WechatAccountService.*;

/** Validates account-local field mappings against that account's actual catalog and reports per-role readiness. */
@RequiredArgsConstructor
final class WechatTemplateMappings {
    private final JdbcTemplate jdbc;
    private final WechatAccountTemplateStore templateStore;
    private final WechatAuthorityTemplateSchemes schemes;
    Map<String, Object> readiness(String accountId, String appId, String mode, boolean enabledAccount, boolean hasSecret) {
        boolean managed = "OPEN_PLATFORM".equals(mode);
        Map<String, String> catalogContents = new HashMap<>();
        jdbc.query("SELECT template_id,content FROM wechat_mp_template_catalog WHERE account_id=?",
                rs -> { catalogContents.put(rs.getString(1), rs.getString(2)); }, accountId);
        Map<String, JSONObject> configured = templateStore.mappings(accountId);
        List<Map<String, Object>> templates = new ArrayList<>();
        var authority = schemes.authoritySchemes();
        for (String role : ROLES) for (String scenario : SCENARIOS) {
            if (!appliesTo(role, scenario)) continue;
            JSONObject template = configured.get(role + ":" + scenario);
            if (APPROVAL_SCENARIO.equals(scenario) && (template == null || template.getBooleanValue("autoManaged")) && authority.stream().noneMatch(s -> role.equals(s.get("role")) && scenario.equals(s.get("scenario")))) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            boolean required = !"staff_review".equals(scenario) || authority.stream().anyMatch(s ->
                    role.equals(s.get("role")) && scenario.equals(s.get("scenario")) && Boolean.TRUE.equals(s.get("required")));
            row.put("required", required);
            row.put("role", role);
            row.put("scenario", scenario);
            row.put("configured", template != null);
            boolean enabled = template != null && template.getBooleanValue("enabled");
            row.put("enabled", enabled);
            row.put("templateId", template == null ? "" : template.getString("templateId"));
            row.put("fields", template == null ? new JSONObject() : template.getJSONObject("fields"));
            row.put("url", template == null ? "" : Objects.toString(template.getString("url"), ""));
            row.put("miniprogram", template == null ? new JSONObject() : template.getJSONObject("miniprogram"));
            String id = template == null ? "" : template.getString("templateId");
            boolean checkCatalog = managed || !catalogContents.isEmpty();
            row.put("status", template == null ? (required ? "TEMPLATE_MISSING" : "OPTIONAL") : !enabled ? "DISABLED"
                    : !checkCatalog ? "READY"
                    : !catalogContents.containsKey(id) ? (managed ? "CATALOG_MISSING" : "READY")
                    : !WechatProvisioningScheme.validExistingFields(catalogContents.get(id), template.getJSONObject("fields"))
                    ? "FIELDS_MISMATCH" : "READY");
            templates.add(row);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("accountId", accountId);
        result.put("appId", appId);
        result.put("mode", mode);
        result.put("enabled", enabledAccount);
        result.put("secretConfigured", hasSecret);
        result.put("callbackConfigured", callbackConfigured(accountId));
        result.put("templates", templates);
        result.put("authoritySchemes", authority);
        // Local configuration readiness is not a successful send or a live provider check.
        result.put("ready", enabledAccount && (managed || hasSecret)
                && templates.stream().filter(row -> Boolean.TRUE.equals(row.get("required"))).allMatch(row -> "READY".equals(row.get("status"))));
        return result;
    }

    void save(String accountId, String mode, Map<String, Object> body) {
        String role = text(body.get("role")).toUpperCase(Locale.ROOT);
        String scenario = text(body.get("scenario")).toLowerCase(Locale.ROOT);
        if (!ROLES.contains(role)) throw new BusinessException(400, "通知角色不正确");
        if (!SCENARIOS.contains(scenario) || !appliesTo(role, scenario)) throw new BusinessException(400, "通知场景不正确");
        String templateId = required(body.get("templateId"), "请选择或填写微信模板 ID", 128);
        if (!templateId.matches("[A-Za-z0-9_-]{6,128}")) throw new BusinessException(400, "微信模板 ID 格式不正确");
        boolean enabled = body.get("enabled") == null || bool(body.get("enabled"));
        JSONObject fields = body.get("fields") instanceof JSONObject object ? object : JSON.parseObject(JSON.toJSONString(body.get("fields")));
        if (fields == null || fields.isEmpty()) {
            Map<String, Object> authority = schemes.authorityScheme(role, scenario);
            if (authority != null && authority.get("fields") instanceof Map<?, ?> map)
                fields = JSON.parseObject(JSON.toJSONString(map));
        }
        fields = validateFields(fields);
        if (!OfficialWechatService.approvalMappingValid(scenario, fields))
            throw new BusinessException(400, "审批通过模板必须且只能映射审批人和审批时间");
        if ("OPEN_PLATFORM".equals(mode)) {
            List<String> matched = jdbc.query("SELECT content FROM wechat_mp_template_catalog WHERE account_id=? AND template_id=?",
                    (rs, index) -> Objects.toString(rs.getString("content"), ""), accountId, templateId);
            if (matched.isEmpty()) {
                Integer stored = enabled ? 0 : jdbc.queryForObject("SELECT COUNT(*) FROM wechat_mp_template " +
                        "WHERE account_id=? AND role=? AND scenario=? AND template_id=?", Integer.class,
                        accountId, role, scenario, templateId);
                if (stored == null || stored == 0)
                    throw new BusinessException(409, "请先同步并选择本公众号拥有的微信模板");
            }
            if (!matched.isEmpty() && !WechatProvisioningScheme.validExistingFields(matched.get(0), fields))
                throw new BusinessException(400, "模板参数必须与该微信模板的变量一致");
        }
        String url = text(body.get("url"));
        if (!url.isBlank()) validateUrl(url);
        JSONObject mini = null;
        if (body.get("miniprogram") instanceof Map<?, ?> map && !map.isEmpty()) {
            mini = JSON.parseObject(JSON.toJSONString(map));
            applyMiniProgramValidation(mini);
        }
        String source = "AUTHORITY".equalsIgnoreCase(text(body.get("source"))) ? "AUTHORITY" : "LOCAL";
        jdbc.update("INSERT INTO wechat_mp_template(account_id,role,scenario,template_id,fields_json,url,miniprogram_json,source,enabled) " +
                        "VALUES(?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE template_id=VALUES(template_id),fields_json=VALUES(fields_json)," +
                        "url=VALUES(url),miniprogram_json=VALUES(miniprogram_json),source=VALUES(source),enabled=VALUES(enabled)",
                accountId, role, scenario, templateId, fields.toJSONString(),
                url.isBlank() ? null : url, mini == null ? null : mini.toJSONString(), source, enabled ? 1 : 0);
    }

    private JSONObject validateFields(JSONObject fields) {
        if (fields == null || fields.isEmpty() || fields.size() > 20) throw new BusinessException(400, "请配置 1 到 20 个模板参数");
        JSONObject normalized = new JSONObject();
        for (String key : fields.keySet()) {
            String name = key == null ? "" : key.trim();
            if (!WechatProvisioningScheme.validKey(name))
                throw new BusinessException(400, "模板参数 " + name + " 不是微信官方支持的类型");
            String source = text(fields.get(key));
            if (!com.delta.common.notification.NotificationTemplateSources.KEYS.contains(source)) throw new BusinessException(400, "模板参数 " + name + " 缺少系统数据源");
            normalized.put(name, source);
        }
        return normalized;
    }

    private static void applyMiniProgramValidation(JSONObject mini) {
        String appid = text(mini.getString("appid"));
        String pagepath = text(mini.getString("pagepath"));
        if (appid.isBlank() && pagepath.isBlank()) return;
        if (!appid.matches("[A-Za-z0-9_-]{2,64}") || pagepath.isBlank() || pagepath.length() > 200)
            throw new BusinessException(400, "小程序 AppID 和页面路径需要同时填写且格式正确");
    }

    private static void validateUrl(String value) {
        if (value.length() > 2000) throw new BusinessException(400, "模板跳转链接过长");
        try {
            URI uri = URI.create(value.trim());
            if (!Set.of("http", "https").contains(Objects.toString(uri.getScheme(), "").toLowerCase(Locale.ROOT))
                    || uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null)
                throw new IllegalArgumentException();
        } catch (Exception error) {
            throw new BusinessException(400, "模板跳转链接必须是有效的 HTTP/HTTPS 地址");
        }
    }

    private boolean callbackConfigured(String accountId) {
        String value = jdbc.queryForObject("SELECT callback_token_encrypted FROM wechat_mp_account WHERE id=?", String.class, accountId);
        return value != null && !value.isBlank();
    }

}
