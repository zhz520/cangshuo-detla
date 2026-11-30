package com.delta.notification.service;

import com.alibaba.fastjson2.JSONObject;
import com.delta.common.exception.BusinessException;
import com.delta.common.security.SecretCipher;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.delta.platform.PlatformService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.mockito.Mockito;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

class WechatAccountServiceTest {
    @Test void displayChoiceIsLocalToOneAccountTemplateAndCanBeCleared() {
        for(String id:java.util.List.of("one","two")){
            jdbc.update("INSERT INTO wechat_mp_account(id,name,app_id) VALUES(?,?,?)",id,id,id);
            jdbc.update("INSERT INTO wechat_mp_template_catalog(account_id,template_id,title,content) VALUES(?,'shared','测试','产品：{{thing7.DATA}}')",id);
        }
        service.setDisplayField("one","shared","thing7");
        assertThat(service.catalog("one").get(0)).containsEntry("priorityDisplayOverride","thing7");
        assertThat(service.catalog("two").get(0)).containsEntry("priorityDisplayOverride","");
        assertThatThrownBy(()->service.setDisplayField("one","shared","thing3")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->service.setDisplayField("absent","shared","thing7")).isInstanceOf(BusinessException.class);
        service.setDisplayField("one","shared","");
        assertThat(service.catalog("one").get(0)).containsEntry("priorityDisplayOverride","");
    }
    private JdbcTemplate jdbc;
    private WechatAccountService service;
    private PlatformService platform;

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:wechat_accounts;MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS wechat_mp_display_preference");
        jdbc.execute("CREATE TABLE wechat_mp_display_preference(account_id VARCHAR(36),template_id VARCHAR(128),field_key VARCHAR(64),PRIMARY KEY(account_id,template_id))");
        jdbc.execute("DROP TABLE IF EXISTS wechat_mp_template");
        jdbc.execute("DROP TABLE IF EXISTS wechat_mp_template_catalog");
        jdbc.execute("DROP TABLE IF EXISTS wechat_mp_account");
        jdbc.execute("CREATE TABLE wechat_mp_account(id VARCHAR(36) PRIMARY KEY,name VARCHAR(80) NOT NULL," +
                "app_id VARCHAR(64) NOT NULL UNIQUE,app_secret_encrypted VARCHAR(512),callback_token_encrypted VARCHAR(512)," +
                "aes_key_encrypted VARCHAR(512),account_mode VARCHAR(16) NOT NULL DEFAULT 'DIRECT',is_default TINYINT NOT NULL DEFAULT 0," +
                "enabled TINYINT NOT NULL DEFAULT 1,last_checked_at TIMESTAMP NULL,last_error VARCHAR(160)," +
                "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE wechat_mp_template_catalog(account_id VARCHAR(36) NOT NULL,template_id VARCHAR(128) NOT NULL," +
                "title VARCHAR(160) NOT NULL,content TEXT,primary_industry VARCHAR(80),deputy_industry VARCHAR(80)," +
                "synced_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,PRIMARY KEY(account_id,template_id))");
        jdbc.execute("CREATE TABLE wechat_mp_template(id BIGINT AUTO_INCREMENT PRIMARY KEY,account_id VARCHAR(36) NOT NULL," +
                "role VARCHAR(16) NOT NULL,scenario VARCHAR(32) NOT NULL,template_id VARCHAR(128) NOT NULL,fields_json TEXT NOT NULL," +
                "url VARCHAR(2000),miniprogram_json VARCHAR(1000),source VARCHAR(16) NOT NULL DEFAULT 'LOCAL',enabled TINYINT NOT NULL DEFAULT 1," +
                "updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,UNIQUE(account_id,role,scenario))");
        platform = Mockito.mock(PlatformService.class);
        service = new WechatAccountService(jdbc, new SecretCipher("test-only-wechat-encryption-key-32-bytes"), platform,
                Mockito.mock(WechatOpenPlatformClient.class));
    }

    @Test
    void accountSecretsAreEncryptedAndNeverReturnedByList() {
        var saved = service.saveAccount(Map.of(
                "name", "沧炼服务号", "appId", "wx1234567890abcdef", "appSecret", "super-secret-value",
                "defaultAccount", true));

        assertThat(saved).containsEntry("secretConfigured", true).doesNotContainKey("appSecret");
        assertThat(jdbc.queryForObject("SELECT app_secret_encrypted FROM wechat_mp_account", String.class))
                .startsWith("v1:").doesNotContain("super-secret-value");
    }

    @Test
    void templateMappingsArePerRoleAndReadinessTracksMissingScenarios() {
        String accountId = String.valueOf(service.saveAccount(Map.of(
                "name", "沧炼服务号", "appId", "wx1234567890abcdef", "appSecret", "super-secret-value",
                "defaultAccount", true)).get("id"));

        service.saveTemplate(accountId, Map.of(
                "role", "ADMIN", "scenario", "new_order", "templateId", "admin-new-order",
                "fields", Map.of("thing1", "message")));

        assertThat(service.templateFor("ADMIN", "new_order").getString("templateId"))
                .isEqualTo("admin-new-order");
        assertThat(service.missingScenarios("ADMIN")).doesNotContain("new_order").contains("order_status");
        var readiness = service.readiness(accountId);
        assertThat(readiness).containsEntry("secretConfigured", true).containsEntry("ready", false);
    }

    @Test
    void defaultReadinessHasNineteenScopesAndOptionalApprovalIsLocalOrSigned() throws Exception {
        String account = String.valueOf(service.saveAccount(Map.of("name","测试","appId","wx1234567890abcdef","appSecret","fixture")).get("id"));
        var rows=(java.util.List<?>)service.readiness(account).get("templates");
        assertThat(rows).hasSize(19);
        assertThat(service.missingScenarios(account,"GUEST")).containsExactly("new_order","order_status","refund_status","complaint_status");
        for(String role:java.util.List.of("PLAYER","CS","ADMIN"))
            assertThat(service.missingScenarios(account,role)).containsExactly("new_order","order_status","refund_status","complaint_status");
        assertThatThrownBy(()->service.saveTemplate(account, Map.of("role","USER","scenario","staff_review",
                "templateId","local-manual","fields",Map.of("thing1","message")))).isInstanceOf(BusinessException.class);
        service.saveTemplate(account, Map.of("role","CS","scenario","staff_approved","templateId","local-approval",
                "fields",Map.of("thing1","approvalOperator","time2","approvalTime")));
        assertThat(service.scenarioAvailability(account,"CS")).containsEntry("staff_approved",true);
        var signed=new com.fasterxml.jackson.databind.ObjectMapper().readTree("""
                {"wechatTemplates":{"schemes":[{"role":"PLAYER","scenario":"staff_approved","name":"审批"}]}}
                """);
        Mockito.when(platform.projectSnapshot()).thenReturn(signed);
        assertThat(service.scenarioAvailability(account,"PLAYER")).containsEntry("staff_approved",false);
        assertThat(service.scenarioAvailability(account,"ADMIN")).doesNotContainKey("staff_approved");
        assertThat((java.util.List<?>)service.readiness(account).get("templates")).hasSize(21);
        jdbc.update("UPDATE wechat_mp_template SET source='AUTO_SEMANTIC',enabled=0 WHERE scenario='staff_approved'");
        assertThat(service.scenarioAvailability(account,"CS")).doesNotContainKey("staff_approved");
        assertThat((java.util.List<?>)service.readiness(account).get("templates")).hasSize(20);
    }

    @Test
    void invalidTemplateFieldsAreRejectedBeforePersistence() {
        String accountId = String.valueOf(service.saveAccount(Map.of(
                "name", "沧炼服务号", "appId", "wx1234567890abcdef", "appSecret", "super-secret-value",
                "defaultAccount", true)).get("id"));

        assertThatThrownBy(() -> service.saveTemplate(accountId, Map.of(
                "role", "ADMIN", "scenario", "new_order", "templateId", "admin-new-order",
                "fields", Map.of("bad_field", "message"))))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(400));
    }

    @Test
    void authoritySchemePrefillsMappingsButNeverSuppliesATemplateId() throws Exception {
        when(platform.projectSnapshot()).thenReturn(new ObjectMapper().readTree("""
                {"wechatTemplates":{"version":1,"schemes":[{"role":"ADMIN","scenario":"new_order",
                "name":"管理员 · 新订单","templateHint":"新订单待处理","fields":{"thing1":"message"},"priorityDisplaySource":"message","version":2}]}}
                """));
        String accountId = String.valueOf(service.saveAccount(Map.of(
                "name", "沧炼服务号", "appId", "wx1234567890abcdef", "appSecret", "super-secret-value",
                "defaultAccount", true)).get("id"));

        assertThat(service.authoritySchemes()).hasSize(1);
        assertThat(service.authoritySchemes().get(0)).containsEntry("priorityDisplaySource","message").doesNotContainKey("templateId");
        service.saveTemplate(accountId, Map.of(
                "role", "ADMIN", "scenario", "new_order", "templateId", "admin-new-order", "fields", Map.of()));

        assertThat(service.templateFor("ADMIN", "new_order").getString("templateId")).isEqualTo("admin-new-order");
        assertThat(service.templateFor("ADMIN", "new_order").getJSONObject("fields").getString("thing1")).isEqualTo("message");
    }

    @Test
    void verifiedImportIsIdempotentAndNeverReplacesTheDirectLoginAccount() {
        String original = String.valueOf(service.saveAccount(Map.of("name","直连号","appId","wx1234567890abcdef",
                "appSecret","fixture-secret","defaultAccount",true)).get("id"));
        var open = service.importAuthorizedAccount("wx0000000000000001","扫码号");
        assertThat(open).containsEntry("mode","OPEN_PLATFORM").containsEntry("defaultAccount",false)
                .doesNotContainKeys("appSecret","accessToken","refreshToken");
        assertThat(service.importAuthorizedAccount("wx0000000000000001","扫码号").get("id")).isEqualTo(open.get("id"));
        assertThat(service.importAuthorizedAccount("wx1234567890abcdef","扫码同一公众号"))
                .containsEntry("id",original).containsEntry("mode","DIRECT");
        assertThat(service.accounts()).hasSize(2);
        assertThat(service.defaultAppId()).isEqualTo("wx1234567890abcdef");
        assertThatThrownBy(() -> service.saveAccount(Map.of("name","手工","appId","wx0000000000000002","mode","OPEN_PLATFORM")))
                .isInstanceOf(BusinessException.class);
        service.deleteAccount(String.valueOf(open.get("id")));
        assertThat(service.defaultAppId()).isEqualTo("wx1234567890abcdef");
    }

    @Test
    @SuppressWarnings("unchecked")
    void disabledMappingKeepsItsSettingsButCannotBeSentUntilReenabled() {
        String accountId = service.saveAccount(Map.of("name", "测试直连号", "appId", "wx1234567890abcdef",
                "appSecret", "fixture-only", "defaultAccount", true)).get("id").toString();
        var off = service.saveTemplate(accountId, Map.of("role", "ADMIN", "scenario", "new_order", "templateId", "sample-template",
                "fields", Map.of("thing1", "productName"), "enabled", false));
        var rows = (java.util.List<Map<String, Object>>) off.get("templates");
        assertThat(rows).filteredOn(row -> row.get("role").equals("ADMIN") && row.get("scenario").equals("new_order"))
                .singleElement().satisfies(row -> assertThat(row).containsEntry("configured", true).containsEntry("enabled", false)
                        .containsEntry("status", "DISABLED").containsEntry("templateId", "sample-template"));
        assertThat(service.templateFor("ADMIN", "new_order")).isNull();
        service.saveTemplate(accountId, Map.of("role", "ADMIN", "scenario", "new_order", "templateId", "sample-template",
                "fields", Map.of("thing1", "productName"), "enabled", true));
        assertThat(service.templateFor("ADMIN", "new_order").getJSONObject("fields").getString("thing1")).isEqualTo("productName");
    }

    @Test
    @SuppressWarnings("unchecked")
    void managedTemplateMustBelongToSelectedAccountAndUseItsActualFields() {
        String first = service.importAuthorizedAccount("wx0000000000000001", "第一公众号").get("id").toString();
        String second = service.importAuthorizedAccount("wx0000000000000002", "第二公众号").get("id").toString();
        jdbc.update("INSERT INTO wechat_mp_template_catalog(account_id,template_id,title,content) VALUES(?,?,?,?)",
                first, "actual-template", "订单通知", "状态：{{thing3.DATA}}\n时间：{{time7.DATA}}");
        Map<String, Object> mapping = Map.of("role", "ADMIN", "scenario", "new_order", "templateId", "actual-template",
                "fields", Map.of("thing3", "status", "time7", "time"));
        assertThatThrownBy(() -> service.saveTemplate(second, mapping))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(409));
        assertThatThrownBy(() -> service.saveTemplate(first, Map.of("role", "ADMIN", "scenario", "new_order",
                "templateId", "actual-template", "fields", Map.of("thing1", "status"))))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(400));
        service.saveTemplate(first, mapping);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wechat_mp_template WHERE account_id=?", Integer.class, first))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wechat_mp_template WHERE account_id=?", Integer.class, second))
                .isZero();
        assertThat(service.templateFor(first, "ADMIN", "new_order")).isNotNull();
        jdbc.update("UPDATE wechat_mp_template_catalog SET content=? WHERE account_id=? AND template_id=?",
                "状态：{{thing99.DATA}}\n时间：{{time7.DATA}}", first, "actual-template");
        var changed = (java.util.List<Map<String, Object>>) service.readiness(first).get("templates");
        assertThat(changed).filteredOn(row -> row.get("role").equals("ADMIN") && row.get("scenario").equals("new_order"))
                .singleElement().satisfies(row -> assertThat(row).containsEntry("status", "FIELDS_MISMATCH"));
        assertThat(service.templateFor(first, "ADMIN", "new_order")).isNull();
        assertThat(service.missingScenarios(first, "ADMIN")).contains("new_order");
        jdbc.update("DELETE FROM wechat_mp_template_catalog WHERE account_id=?", first);
        var rows = (java.util.List<Map<String, Object>>) service.readiness(first).get("templates");
        assertThat(rows).filteredOn(row -> row.get("role").equals("ADMIN") && row.get("scenario").equals("new_order"))
                .singleElement().satisfies(row -> assertThat(row).containsEntry("status", "CATALOG_MISSING"));
        assertThatThrownBy(() -> service.saveTemplate(first, mapping))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(409));
        var disabled = new java.util.HashMap<>(mapping);
        disabled.put("enabled", false);
        service.saveTemplate(first, disabled);
        assertThat(jdbc.queryForObject("SELECT enabled FROM wechat_mp_template WHERE account_id=?", Integer.class, first)).isZero();
    }

    @Test
    void theSameDatabaseCannotReuseAnAppId() {
        service.saveAccount(Map.of("name", "A", "appId", "wx1234567890abcdef", "appSecret", "secret-a"));

        assertThatThrownBy(() -> service.saveAccount(Map.of(
                "name", "B", "appId", "wx1234567890abcdef", "appSecret", "secret-b")))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(409));
    }
}
