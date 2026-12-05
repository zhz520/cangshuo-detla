package com.delta.admin.controller;

import com.delta.system.service.config.InstanceWebUrls;
import com.delta.common.config.SecurityConfig;
import com.delta.common.exception.GlobalExceptionHandler;
import com.delta.common.redis.service.RedisService;
import com.delta.common.security.filter.JwtAuthenticationFilter;
import com.delta.common.security.handler.AccessDeniedHandlerImpl;
import com.delta.common.security.handler.AuthenticationEntryPointImpl;
import com.delta.common.security.service.TokenService;
import com.delta.system.controller.SysConfigController;
import com.delta.system.service.impl.SysConfigServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = SysConfigBatchTransactionTest.Config.class, properties = {
        "spring.profiles.active=test", "spring.sql.init.mode=never", "springdoc.api-docs.enabled=false",
        "management.health.defaults.enabled=false", "wx.pay.enabled=true"})
@AutoConfigureMockMvc
class SysConfigBatchTransactionTest {
    @Configuration
    @EnableAutoConfiguration(exclude = {RedisAutoConfiguration.class, UserDetailsServiceAutoConfiguration.class},
            excludeName = "com.alibaba.druid.spring.boot3.autoconfigure.DruidDataSourceAutoConfigure")
    @MapperScan("com.delta.system.mapper")
    @Import({SysConfigController.class, SysConfigServiceImpl.class, GlobalExceptionHandler.class, SecurityConfig.class,
            JwtAuthenticationFilter.class, AuthenticationEntryPointImpl.class, AccessDeniedHandlerImpl.class})
    static class Config {
        @Bean InstanceWebUrls.Source registeredDomains() {
            return () -> new InstanceWebUrls(List.of("shop.test", "staff.test"));
        }
        @Bean DataSource dataSource() {
            var db = new JdbcDataSource();
            db.setURL("jdbc:h2:mem:config_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
            return db;
        }
    }

    private static final String BASE = "/api/system/config";
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @MockBean RedisService redis;
    @MockBean TokenService tokens;

    @BeforeEach void createSyntheticSchema() {
        jdbc.execute("DROP TABLE IF EXISTS sys_config");
        jdbc.execute("CREATE TABLE sys_config (id BIGINT AUTO_INCREMENT PRIMARY KEY, config_key VARCHAR(150) UNIQUE,"
                + "config_value VARCHAR(16000), config_name VARCHAR(200), config_group VARCHAR(100), "
                + "value_type VARCHAR(100), remark VARCHAR(1024), created_at TIMESTAMP, updated_at TIMESTAMP)");
    }

    private long seed(String key, String value) {
        jdbc.update("INSERT INTO sys_config(config_key,config_value) VALUES(?,?)", key, value);
        return jdbc.queryForObject("SELECT id FROM sys_config WHERE config_key=?", Long.class, key);
    }

    private String value(String key) {
        return jdbc.queryForObject("SELECT config_value FROM sys_config WHERE config_key=?", String.class, key);
    }

    @Test void invalidLaterValueRollsBackEarlierWriteAndValidBatchCommits() throws Exception {
        long entry = seed("order.purchase_enabled", "true"), amount = seed("withdraw.min_amount", "5");
        var first = Map.of("id", entry, "configKey", "order.purchase_enabled", "configValue", "false");
        for (String second : List.of("-1", "7.50")) {
            boolean invalid = second.startsWith("-");
            mvc.perform(put(BASE + "/batch").contextPath("/api").with(user("fixture").roles("ADMIN"))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(List.of(first, Map.of("id", amount, "configValue", second)))))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(invalid ? 400 : 200));
            assertThat(value("order.purchase_enabled")).isEqualTo(invalid ? "true" : "false");
            assertThat(value("withdraw.min_amount")).isEqualTo(invalid ? "5" : "7.50");
        }
    }

    @Test void allFourUrlKeysUsePersistedIdentityAndReturn400WithOnlyThisInstancesDomains() throws Exception {
        long first = seed("site_name", "original");
        for (String key : List.of(InstanceWebUrls.CUSTOMER, InstanceWebUrls.STAFF,
                InstanceWebUrls.CUSTOMER_CALLBACK, InstanceWebUrls.STAFF_CALLBACK)) {
            long id = seed(key, "");
            var bad = Map.of("id", id, "configKey", key, "configValue", "https://other-tenant.test");
            for (boolean batch : List.of(false, true)) {
                mvc.perform(put(BASE + (batch ? "/batch" : "")).contextPath("/api").with(user("fixture").roles("ADMIN"))
                        .header("Host", "other-tenant.test").header("X-Forwarded-Host", "other-tenant.test")
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(batch
                                ? List.of(Map.of("id", first, "configValue", "edited"), bad) : bad)))
                        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400))
                        .andExpect(jsonPath("$.msg").value(org.hamcrest.Matchers.allOf(
                                org.hamcrest.Matchers.containsString(key), org.hamcrest.Matchers.containsString("shop.test、staff.test"))));
                assertThat(value(key)).isEmpty();
                assertThat(value("site_name")).isEqualTo("original");
            }
            mvc.perform(put(BASE).contextPath("/api").with(user("fixture").roles("ADMIN")).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(Map.of("id", id, "configValue", "https://SHOP.test/"))))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
            assertThat(value(key)).isIn("https://shop.test", "https://shop.test/");
        }
    }

    @Test void adminReadDoesNotChangeStoredCallbackUrls() throws Exception {
        long id = seed(InstanceWebUrls.STAFF_CALLBACK, "https://staff.test/mobile/wechat-binding");
        mvc.perform(get(BASE + "/list").contextPath("/api").with(user("fixture").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
        assertThat(value(InstanceWebUrls.STAFF_CALLBACK)).isEqualTo("https://staff.test/mobile/wechat-binding");
        String foreign = "https://foreign.test/mobile/wechat-binding";
        jdbc.update("UPDATE sys_config SET config_value=? WHERE id=?", foreign, id);
        mvc.perform(get(BASE + "/list").contextPath("/api").with(user("fixture").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
        assertThat(value(InstanceWebUrls.STAFF_CALLBACK)).isEqualTo(foreign);
    }

    @Test void chatSmsSwitchDefaultsOnAndRoundTripsThroughAdminAndPublicViews() throws Exception {
        String key = "chat.sms_remind.enabled";
        mvc.perform(get(BASE + "/site").contextPath("/api"))
                .andExpect(jsonPath("$.data.chat_sms_remind_enabled").value("true"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_config", Integer.class)).isZero();
        String savedRow = "$.data[?(@.configKey == 'chat.sms_remind.enabled')].configValue";
        mvc.perform(get(BASE + "/list").contextPath("/api").with(user("fixture").roles("ADMIN")))
                .andExpect(jsonPath(savedRow, org.hamcrest.Matchers.contains("true")));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_config", Integer.class)).isZero();
        Long id = null;
        for (String value : List.of("false", "invalid", "true")) {
            boolean invalid = value.equals("invalid");
            mvc.perform(put(BASE + "/batch").contextPath("/api").with(user("fixture").roles("ADMIN"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsBytes(List.of(id == null ? Map.of("configKey",key,"configValue",value) : Map.of("id",id,"configKey",key,"configValue",value)))))
                    .andExpect(jsonPath("$.code").value(invalid ? 400 : 200));
            id = jdbc.queryForObject("SELECT id FROM sys_config WHERE config_key=?", Long.class,key);
            String expected = invalid ? "false" : value;
            mvc.perform(get(BASE + "/list").contextPath("/api").with(user("fixture").roles("ADMIN")))
                    .andExpect(jsonPath(savedRow, org.hamcrest.Matchers.contains(expected)));
            mvc.perform(get(BASE + "/site").contextPath("/api"))
                    .andExpect(jsonPath("$.data.chat_sms_remind_enabled").value(expected));
        }
    }

    @Test void publicReadNeverSeedsOrReturnsCredentialsAndAdminViewDoesNotWriteItsMask() throws Exception {
        seed("wechat.official.app_secret", "fixture-private-value");
        seed("sms.gateway.secret", "fixture-retired-value");
        var pub = mvc.perform(get(BASE + "/site").contextPath("/api").header("X-Role", "ADMIN"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.wx_pay_enabled").value("false"))
                .andReturn().getResponse();
        assertThat(pub.getContentAsString()).doesNotContain("fixture-private-value", "fixture-retired-value", "app_secret");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_config", Integer.class)).isEqualTo(2);

        mvc.perform(get(BASE + "/list").contextPath("/api").header("X-Role", "ADMIN")).andExpect(status().isUnauthorized());
        mvc.perform(put(BASE).contextPath("/api").with(user("fixture").roles("CS"))
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        var list = mvc.perform(get(BASE + "/list").contextPath("/api").with(user("fixture").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200)).andReturn().getResponse();
        assertThat(list.getContentAsString()).doesNotContain("fixture-private-value", "fixture-retired-value", "sms.gateway.secret");
        var rows = json.readTree(list.getContentAsByteArray()).required("data");
        var secretRow = java.util.stream.StreamSupport.stream(rows.spliterator(), false)
                .filter(row -> "wechat.official.app_secret".equals(row.path("configKey").asText()))
                .findFirst().orElseThrow();
        assertThat(secretRow.path("configValue").asText()).isEqualTo("********");
        assertThat(value("wechat.official.app_secret")).isEqualTo("fixture-private-value");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_config", Integer.class)).isEqualTo(2); // GET is read-only
    }

    @Test void rechargeRoutesKeepEnvelopeForInvalidAndValidLists() throws Exception {
        mvc.perform(put(BASE + "/recharge-packages").contextPath("/api").with(user("fixture").roles("ADMIN"))
                .contentType(MediaType.APPLICATION_JSON).content("[{}]"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(500));
        mvc.perform(put(BASE + "/recharge-packages").contextPath("/api").with(user("fixture").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(List.of(Map.of("id", "fixture-pack", "amount", 10, "bonus", 0)))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
        mvc.perform(get(BASE + "/recharge-packages").contextPath("/api").with(user("fixture").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value("fixture-pack"))
                .andExpect(jsonPath("$.data[0].enabled").value(true));
    }
}
