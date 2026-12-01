package com.delta.admin;

import com.delta.common.config.SecurityConfig;
import com.delta.common.membership.CustomerMembershipQuery;
import com.delta.common.security.filter.JwtAuthenticationFilter;
import com.delta.common.security.handler.AccessDeniedHandlerImpl;
import com.delta.common.security.handler.AuthenticationEntryPointImpl;
import com.delta.common.security.service.TokenService;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantProperties;
import com.delta.common.tenant.TenantRegistry;
import com.delta.common.tenant.TenantRequestFilter;
import com.delta.common.tenant.TenantRoutingDataSource;
import com.delta.order.service.ReviewAuthorConsent;
import com.delta.user.controller.PublicUserHomeController;
import com.delta.user.service.PublicUserHomeService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitConfig(PublicUserHomeIntegrationTest.Config.class)
@WebAppConfiguration
class PublicUserHomeIntegrationTest {
    static final String ID = "9007199254740993";
    static final String A_ONLY_ID = "77";
    static final String PLAYER = "9007199254740995";
    static final String PUBLIC_AVATAR = "/file/site-a/2026/11/20/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.png";
    static final String HOME = "/app/users/" + ID + "/home";
    static final String HOST_A = "a.example.test";
    static final String HOST_B = "b.example.test";

    @MockBean TokenService tokens;
    @org.springframework.beans.factory.annotation.Autowired WebApplicationContext application;

    @Test
    void anonymousReadUsesOnlyHostDatabaseAndReturnsTheExactAllowlist() throws Exception {
        MockMvc mvc = mvc();
        var result = mvc.perform(get(HOME).with(r -> { r.setServerName(HOST_A); return r; }))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.id").value(ID))
                .andExpect(jsonPath("$.data.playerId").value(PLAYER))
                .andExpect(jsonPath("$.data.verifiedPlayer").value(true))
                .andExpect(jsonPath("$.data.nickname").value("甲 ****"))
                .andExpect(jsonPath("$.data.avatar").value(PUBLIC_AVATAR))
                .andExpect(jsonPath("$.data.joinedAt").value("2026-11-23"))
                .andExpect(jsonPath("$.data.reviewCount").value(1))
                .andExpect(jsonPath("$.data.membership.rank").value(1)).andReturn();
        var body = new com.fasterxml.jackson.databind.ObjectMapper().readTree(result.getResponse().getContentAsByteArray())
                .path("data");
        assertThat(body.fieldNames()).toIterable().containsExactlyInAnyOrder("id", "nickname", "avatar", "membership",
                "playerId", "verifiedPlayer", "reviewCount", "joinedAt");
        assertThat(body.path("membership").fieldNames()).toIterable()
                .containsExactlyInAnyOrder("code", "name", "rank", "iconKey", "iconUrl", "iconSize");

        mvc.perform(get(HOME).header("X-Forwarded-Host", HOST_A).with(r -> { r.setServerName(HOST_B); return r; }))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.nickname").value("乙"))
                .andExpect(jsonPath("$.data.avatar").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.membership").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.playerId").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.verifiedPlayer").value(false))
                .andExpect(jsonPath("$.data.reviewCount").value(0));
        String aOnlyHome = "/app/users/" + A_ONLY_ID + "/home";
        mvc.perform(get(aOnlyHome).with(r -> { r.setServerName(HOST_A); return r; }))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(A_ONLY_ID));
        mvc.perform(get(aOnlyHome).header("X-Forwarded-Host", HOST_A).with(r -> { r.setServerName(HOST_B); return r; }))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.msg").value("用户主页不存在"));
        mvc.perform(get(HOME).header("X-Forwarded-Host", HOST_A).with(r -> { r.setServerName("unknown.test"); return r; }))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.data").doesNotExist());
        assertThat(TenantContext.currentIdOrNull()).isNull();
    }

    @Test
    void unavailableProfilesMatchAndAnonymousWritesAreNotAllowed() throws Exception {
        MockMvc mvc = mvc();
        String expected = null;
        for (String id : List.of("2", "3", "4", "5", "78", "9223372036854775808")) {
            String body = mvc.perform(get("/app/users/" + id + "/home").with(r -> { r.setServerName(HOST_A); return r; }))
                    .andExpect(status().isNotFound()).andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(jsonPath("$.msg").value("用户主页不存在")).andReturn().getResponse().getContentAsString();
            if (expected == null) expected = body;
            else assertThat(body).isEqualTo(expected);
        }
        mvc.perform(post(HOME).with(r -> { r.setServerName(HOST_A); return r; }))
                .andExpect(jsonPath("$.code").value(401));
    }

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(application)
                .addFilters(new TenantRequestFilter(application.getBean(TenantRegistry.class),
                        new com.fasterxml.jackson.databind.ObjectMapper()))
                .apply(springSecurity()).build();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({SecurityConfig.class, JwtAuthenticationFilter.class, AuthenticationEntryPointImpl.class,
            AccessDeniedHandlerImpl.class, PublicUserHomeController.class, PublicUserHomeService.class,
            CustomerMembershipQuery.class})
    static class Config {
        @Bean TenantRegistry tenants() {
            var properties = new TenantProperties();
            properties.setEnabled(true);
            var a = new TenantProperties.Tenant();
            a.setHosts(List.of(HOST_A));
            var b = new TenantProperties.Tenant();
            b.setHosts(List.of(HOST_B));
            properties.setTenants(Map.of("site-a", a, "site-b", b));
            return new TenantRegistry(properties);
        }

        @Bean JdbcTemplate jdbc() {
            return new JdbcTemplate(new TenantRoutingDataSource(Map.of(
                    "site-a", tenant("site-a", true), "site-b", tenant("site-b", false))));
        }

        private DriverManagerDataSource tenant(String name, boolean primary) {
            var ds = new DriverManagerDataSource("jdbc:h2:mem:public-user-home-" + name + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
            var db = new JdbcTemplate(ds);
            db.execute("CREATE TABLE `user`(id BIGINT PRIMARY KEY,nickname VARCHAR(64),avatar VARCHAR(512),created_at TIMESTAMP,"
                    + "openid VARCHAR(64),status INT,deleted INT,is_guest INT,phone VARCHAR(32),password VARCHAR(128))");
            db.execute("CREATE TABLE player(id BIGINT PRIMARY KEY,openid VARCHAR(64),status VARCHAR(20),level INT,deleted INT)");
            db.execute("CREATE TABLE player_level(id INT PRIMARY KEY,status INT,deleted INT)");
            db.execute("CREATE TABLE review(id BIGINT PRIMARY KEY,user_id BIGINT,deleted INT,created_at TIMESTAMP)");
            db.execute("CREATE TABLE operation_log(module VARCHAR(50),operation VARCHAR(50),operator_type VARCHAR(20),"
                    + "operator_id BIGINT,target_type VARCHAR(50),target_id BIGINT,created_at TIMESTAMP)");
            db.execute("CREATE TABLE sys_config(config_key VARCHAR(64),config_value VARCHAR(512))");
            db.execute("CREATE TABLE `order`(id BIGINT PRIMARY KEY,user_id BIGINT)");
            db.execute("CREATE TABLE payment(order_id BIGINT,status VARCHAR(20),amount DECIMAL,refund_amount DECIMAL)");
            db.update("INSERT INTO `user` VALUES(?,?,?,TIMESTAMP '2026-11-23 14:22:54','fixture-openid',1,0,0,'fixture-phone','fixture-password')",
                    Long.parseLong(ID), primary ? "甲 13900000000" : "乙",
                    primary ? PUBLIC_AVATAR : "/file/site-a/2026/11/20/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb.png");
            db.update("INSERT INTO player_level VALUES(1,?,0)", primary ? 1 : 0);
            db.update("INSERT INTO player VALUES(?,'fixture-openid','ACTIVE',1,0)", Long.parseLong(PLAYER));
            if (primary) {
                db.update("INSERT INTO sys_config VALUES('membership.enabled','true')");
                db.update("INSERT INTO `user`(id,nickname,status,deleted,is_guest) VALUES(?,'仅 A 租户',1,0,0)",
                        Long.parseLong(A_ONLY_ID));
                db.update("INSERT INTO `user`(id,status,deleted,is_guest) VALUES(2,0,0,0),(3,1,1,0),(4,0,1,0),(5,1,0,1)");
                db.update("INSERT INTO review VALUES(1,?,0,TIMESTAMP '2026-11-23 14:22:55'),(2,?,0,TIMESTAMP '2026-11-23 14:22:55')",
                        Long.parseLong(ID), Long.parseLong(ID));
                db.update(ReviewAuthorConsent.RECORD_SQL, Long.parseLong(ID), 1,
                        java.time.LocalDateTime.parse("2026-11-23T14:22:55"));
            }
            return ds;
        }
    }
}
