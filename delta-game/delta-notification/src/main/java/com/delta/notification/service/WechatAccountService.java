package com.delta.notification.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.fasterxml.jackson.databind.JsonNode;
import com.delta.common.exception.BusinessException;
import com.delta.common.security.SecretCipher;
import com.delta.platform.PlatformService;
import static com.delta.notification.service.WechatAccountTemplateStore.truncate;
import com.delta.notification.service.WechatAccountRegistry.Account;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Owns the tenant's official account credentials and the templates that are
 * valid for that account. Template IDs are account-specific and must never be
 * copied between tenants or between official accounts.
 */
/** 按当前公众号账号组织配置、授权与模板操作；账号参数不能用另一个公众号的模板或授权状态替代。 */
@Service
public class WechatAccountService {
    public static final List<String> ROLES = List.of("USER", "PLAYER", "ADMIN", "CS");
    public static final String APPROVAL_SCENARIO = "staff_approved";
    public static final List<String> SCENARIOS = List.of(
            "new_order", "order_status", "refund_status", "complaint_status", "staff_review", APPROVAL_SCENARIO);
    static boolean approvalRole(String role) { return "ADMIN".equals(role) || "CS".equals(role) || "PLAYER".equals(role); }
    static boolean appliesTo(String role, String scenario) { return ROLES.contains(role) && SCENARIOS.contains(scenario) && (!Set.of("staff_review", APPROVAL_SCENARIO).contains(scenario) || approvalRole(role)); }

    static List<String> scenariosFor(String role, boolean includeApproval) {
        return SCENARIOS.stream().filter(s -> appliesTo(role,s) && (includeApproval || !APPROVAL_SCENARIO.equals(s))).toList();
    }

    private final JdbcTemplate jdbc;
    private final SecretCipher secrets;
    private final WechatAccountRegistry registry;
    private final WechatAuthorityTemplateSchemes schemes;
    private final WechatTemplateMappings mappings;
    private final WechatOpenPlatformClient openPlatform;
    private final WechatAccountTemplateStore templateStore;

    public WechatAccountService(JdbcTemplate jdbc, SecretCipher secrets, PlatformService platform, WechatOpenPlatformClient openPlatform) {
        this.jdbc = jdbc;
        this.secrets = secrets;
        this.registry = new WechatAccountRegistry(jdbc,secrets);
        this.schemes = new WechatAuthorityTemplateSchemes(platform);
        this.openPlatform = openPlatform;
        this.templateStore = new WechatAccountTemplateStore(jdbc);
        this.mappings = new WechatTemplateMappings(jdbc,templateStore,schemes);
    }

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private final ConcurrentHashMap<String, AccessToken> accessTokens = new ConcurrentHashMap<>();

    private record AccessToken(String value, long expiresAt) {}

    public List<Map<String, Object>> accounts() { return registry.accounts(); }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> saveAccount(Map<String, Object> body) { return registry.saveAccount(body); }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> importAuthorizedAccount(String appId, String name) { return registry.importAuthorizedAccount(appId,name); }

    @Transactional(rollbackFor = Exception.class)
    public void deleteAccount(String id) { registry.deleteAccount(id); }

    public Map<String, Object> accountSummary(String id) { return registry.accountSummary(id); }

    @Transactional(rollbackFor=Exception.class)
    public void setDisplayField(String accountId,String templateId,String fieldKey) {
        if(fieldKey==null || (!fieldKey.isEmpty() && !fieldKey.matches("[A-Za-z_]+[0-9]{0,4}")) || fieldKey.length()>64)
            throw new BusinessException(400,"请选择当前模板的字段");
        var found=jdbc.queryForList("SELECT content FROM wechat_mp_template_catalog WHERE account_id=? AND template_id=? FOR UPDATE",String.class,accountId,templateId);
        if(found.size()!=1 || registry.requireAccount(accountId)==null) throw new BusinessException(404,"本公众号目录中没有该模板");
        if(fieldKey.isEmpty()) {
            jdbc.update("DELETE FROM wechat_mp_display_preference WHERE account_id=? AND template_id=?",accountId,templateId);
            return;
        }
        if(!Objects.toString(found.get(0),"").contains("{{"+fieldKey+".DATA}}")) throw new BusinessException(400,"模板字段已变化，请刷新目录");
        jdbc.update("INSERT INTO wechat_mp_display_preference(account_id,template_id,field_key) VALUES(?,?,?) ON DUPLICATE KEY UPDATE field_key=VALUES(field_key)",accountId,templateId,fieldKey);
    }

    public List<Map<String, Object>> catalog(String accountId) {
        registry.requireAccount(accountId);
        return templateStore.catalog(accountId);
    }

    @Transactional(rollbackFor = Exception.class)
    public List<Map<String, Object>> syncTemplates(String accountId) throws Exception {
        Account account = registry.requireAccount(accountId);
        if (account == null) throw new BusinessException(404, "公众号账号不存在");
        String token = accessToken(account);
        JSONObject response = get("https://api.weixin.qq.com/cgi-bin/template/get_all_private_template?access_token=" + encode(token));
        if (response.getIntValue("errcode") != 0) {
            updateError(accountId, "WECHAT_" + response.getIntValue("errcode"));
            throw new BusinessException(502, "公众号模板同步失败，请检查接口权限（错误码 " + response.getIntValue("errcode") + "）");
        }
        templateStore.replaceCatalog(accountId, response.getJSONArray("template_list"));
        return catalog(accountId);
    }

    public Map<String, Object> readiness(String accountId) {
        Account account = registry.requireAccount(accountId);
        if (account == null) throw new BusinessException(404, "公众号账号不存在");
        return mappings.readiness(accountId,account.appId(),account.mode(),account.enabled(),!account.encryptedSecret().isBlank());
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> saveTemplate(String accountId, Map<String, Object> body) {
        Account account = registry.requireAccount(accountId);
        if (account == null) throw new BusinessException(404, "公众号账号不存在");
        mappings.save(accountId,account.mode(),body);
        return readiness(accountId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteTemplate(String accountId, String role, String scenario) {
        jdbc.update("DELETE FROM wechat_mp_template WHERE account_id=? AND role=? AND scenario=?",
                accountId, role.toUpperCase(Locale.ROOT), scenario.toLowerCase(Locale.ROOT));
    }

    public JSONObject templateFor(String userType, String scenario) {
        Account account = registry.defaultAccount();
        return account == null ? null : templateFor(account.id(), userType, scenario);
    }

    public JSONObject templateFor(String accountId, String userType, String scenario) {
        String role = canonicalRole(userType);
        return appliesTo(role, scenario) ? templateStore.sendableFor(accountId, role, scenario) : null;
    }

    JsonNode provisioningSchemes() { return schemes.provisioningSchemes(); }
    public List<Map<String,Object>> authoritySchemes() { return schemes.authoritySchemes(); }
    public Map<String,Object> authorityScheme(String role,String scenario) { return schemes.authorityScheme(role,scenario); }

    public List<String> missingScenarios(String userType) {
        Account account = registry.defaultAccount();
        return scenarioAvailability(account == null ? null : account.id(), userType).entrySet().stream()
                .filter(e -> !e.getValue()).map(Map.Entry::getKey).toList();
    }

    public List<String> missingScenarios(String accountId, String userType) {
        String role = canonicalRole(userType);
        return scenarioAvailability(accountId, role).entrySet().stream().filter(e -> !e.getValue()).map(Map.Entry::getKey).toList();
    }

    Map<String, Boolean> scenarioAvailability(String accountId, String userType) {
        String role = canonicalRole(userType);
        var review = schemes.authorityScheme(role,"staff_review");
        boolean reviewRequired = review != null && Boolean.TRUE.equals(review.get("required"));
        boolean approval = approvalRole(role) && (schemes.authorityScheme(role, APPROVAL_SCENARIO) != null || accountId != null &&
                jdbc.queryForObject("SELECT COUNT(*) FROM wechat_mp_template WHERE account_id=? AND role=? AND scenario=? AND source<>'AUTO_SEMANTIC'",
                        Integer.class, accountId, role, APPROVAL_SCENARIO) > 0);
        Set<String> configured = accountId == null ? Set.of() : templateStore.configuredScenarios(accountId, role);
        Map<String, Boolean> result = new LinkedHashMap<>();
        for (String s : scenariosFor(role,approval))
            if (!"staff_review".equals(s) || reviewRequired || configured.contains(s)) result.put(s, configured.contains(s));
        return result;
    }

    public String defaultAppId() {
        Account account = registry.defaultAccount();
        return account == null ? "" : account.appId();
    }

    public boolean hasDefaultAccount() {
        return registry.defaultAccount() != null;
    }

    public String defaultAppSecret() {
        Account account = registry.defaultAccount();
        return account == null || account.encryptedSecret().isBlank() ? "" : secrets.decrypt(account.encryptedSecret());
    }

    public String callbackToken(String accountId) {
        String encrypted = jdbc.queryForObject("SELECT callback_token_encrypted FROM wechat_mp_account WHERE id=?", String.class, accountId);
        return encrypted == null || encrypted.isBlank() ? "" : secrets.decrypt(encrypted);
    }

    public String aesKey(String accountId) {
        String encrypted = jdbc.queryForObject("SELECT aes_key_encrypted FROM wechat_mp_account WHERE id=?", String.class, accountId);
        return encrypted == null || encrypted.isBlank() ? "" : secrets.decrypt(encrypted);
    }

    public String appId(String accountId) {
        Account account = registry.requireAccount(accountId);
        if (account == null) throw new BusinessException(404, "公众号账号不存在");
        return account.appId();
    }

    // 发通知取凭据前重新核对公众号仍启用、AppID 和模式未变，不换用默认账号。
    private Account notificationAccount(WechatNotificationSender.Selection sender) {
        Account account = registry.requireAccount(sender.accountId());
        if (account == null || !account.enabled() || !account.appId().equals(sender.appId()) ||
                !account.mode().equals(sender.managed() ? "OPEN_PLATFORM" : "DIRECT"))
            throw new BusinessException(409, "通知发送公众号已变更");
        return account;
    }

    public String notificationToken(WechatNotificationSender.Selection sender) throws Exception {
        return accessToken(notificationAccount(sender));
    }

    String directNotificationSecret(WechatNotificationSender.Selection sender) {
        if (!"DIRECT".equals(sender.status())) throw new BusinessException(409,"非直连发送公众号");
        return secrets.decrypt(notificationAccount(sender).encryptedSecret());
    }

    public String accessTokenOrNull() throws Exception {
        Account account = registry.defaultAccount();
        return account == null ? null : accessToken(account);
    }

    public String accessToken(String accountId) throws Exception {
        Account account = registry.requireAccount(accountId);
        if (account == null) throw new BusinessException(404, "公众号账号不存在");
        return accessToken(account);
    }

    public JSONObject apiGet(String accountId, String pathAndQuery) throws Exception {
        String token = accessToken(accountId);
        String separator = pathAndQuery.contains("?") ? "&" : "?";
        return get("https://api.weixin.qq.com" + pathAndQuery + separator + "access_token=" + encode(token));
    }

    public JSONObject apiPost(String accountId, String pathAndQuery, Object body) throws Exception {
        String token = accessToken(accountId);
        String separator = pathAndQuery.contains("?") ? "&" : "?";
        return post("https://api.weixin.qq.com" + pathAndQuery + separator + "access_token=" + encode(token), body);
    }

    public JSONObject uploadMaterial(String accountId, String type, String filename, String contentType, byte[] bytes) throws Exception {
        if (bytes == null || bytes.length == 0 || bytes.length > 10 * 1024 * 1024) throw new BusinessException(400, "素材必须为 1 字节至 10MB");
        String normalized = Objects.toString(type, "").toLowerCase(Locale.ROOT);
        if (!Set.of("image", "voice", "video", "thumb").contains(normalized)) throw new BusinessException(400, "不支持的素材类型");
        String token = accessToken(accountId);
        String safeName = Objects.toString(filename, "material").replaceAll("[^A-Za-z0-9._-]", "_");
        String boundary = "----delta" + UUID.randomUUID().toString().replace("-", "");
        String head = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"media\"; filename=\"" + safeName +
                "\"\r\nContent-Type: " + Objects.toString(contentType, "application/octet-stream") + "\r\n\r\n";
        String tail = "\r\n--" + boundary + "--\r\n";
        byte[] headBytes = head.getBytes(StandardCharsets.UTF_8), tailBytes = tail.getBytes(StandardCharsets.UTF_8);
        byte[] body = new byte[headBytes.length + bytes.length + tailBytes.length];
        System.arraycopy(headBytes, 0, body, 0, headBytes.length);
        System.arraycopy(bytes, 0, body, headBytes.length, bytes.length);
        System.arraycopy(tailBytes, 0, body, headBytes.length + bytes.length, tailBytes.length);
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create("https://api.weixin.qq.com/cgi-bin/material/add_material?access_token=" +
                        encode(token) + "&type=" + encode(normalized)))
                        .timeout(Duration.ofSeconds(30))
                        .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                        .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200 || response.body().length() > 100_000) throw new BusinessException(502, "微信公众号素材服务暂时不可用");
        return JSON.parseObject(response.body());
    }

    public String exchangeOpenid(String code) throws Exception {
        Account account = registry.defaultAccount();
        if (account == null) return null;
        String appId = account.appId(), secret = secrets.decrypt(account.encryptedSecret());
        if (secret.isBlank()) throw new BusinessException(503, "公众号凭据不完整，请联系管理员");
        String url = "https://api.weixin.qq.com/sns/oauth2/access_token?appid=" + encode(appId) +
                "&secret=" + encode(secret) + "&code=" + encode(code) + "&grant_type=authorization_code";
        JSONObject result = get(url);
        String openid = result.getString("openid");
        if (openid == null || !openid.matches("[A-Za-z0-9_-]{10,128}"))
            throw new BusinessException(400, "微信授权未完成，请重新操作");
        return openid;
    }

    private String accessToken(Account account) throws Exception {
        if (!account.enabled()) throw new BusinessException(403, "该公众号已停用");
        if ("OPEN_PLATFORM".equals(account.mode())) return openPlatform.accessToken(account.appId());
        String cacheKey = Objects.toString(com.delta.common.tenant.TenantContext.currentIdOrNull(), "") + ":" + account.id() + ":" + account.appId();
        AccessToken cached = accessTokens.get(cacheKey);
        if (cached != null && System.currentTimeMillis() < cached.expiresAt()) return cached.value();
        if (account.encryptedSecret().isBlank()) throw new BusinessException(503, "公众号凭据不完整，请先配置 AppSecret");
        JSONObject result = post("https://api.weixin.qq.com/cgi-bin/stable_token",
                Map.of("grant_type", "client_credential", "appid", account.appId(), "secret", secrets.decrypt(account.encryptedSecret())));
        String token = result.getString("access_token");
        if (token == null || token.isBlank()) {
            updateError(account.id(), "WECHAT_TOKEN_UNAVAILABLE");
            throw new BusinessException(502, "公众号凭据校验失败，请检查 AppID、AppSecret 和接口权限");
        }
        accessTokens.put(cacheKey, new AccessToken(token, System.currentTimeMillis() + Math.max(60, result.getIntValue("expires_in") - 120) * 1000L));
        return token;
    }

    private void updateError(String accountId, String code) {
        try { jdbc.update("UPDATE wechat_mp_account SET last_checked_at=CURRENT_TIMESTAMP,last_error=? WHERE id=?",
                truncate(code, 160), accountId); } catch (Exception ignored) {}
    }

    private JSONObject get(String url) throws Exception {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200 || response.body().length() > 100_000)
            throw new BusinessException(502, "微信公众号服务暂时不可用");
        return JSON.parseObject(response.body());
    }

    private JSONObject post(String url, Object body) throws Exception {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(JSON.toJSONString(body))).build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200 || response.body().length() > 100_000)
            throw new BusinessException(502, "微信公众号服务暂时不可用");
        return JSON.parseObject(response.body());
    }

    private static String canonicalRole(String value) {
        String type = Objects.toString(value, "").trim().toUpperCase(Locale.ROOT);
        if ("GUEST".equals(type)) return "USER";
        if ("BOTH".equals(type)) return "ADMIN";
        return ROLES.contains(type) ? type : "USER";
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
