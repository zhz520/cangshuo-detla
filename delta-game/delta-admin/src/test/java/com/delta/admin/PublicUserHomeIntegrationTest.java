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
    @MockBean com.delta.user.service.WalletService wallets;
    @MockBean com.delta.user.service.UserService accounts;
    @MockBean com.delta.user.service.VerifiedPhoneBinding phones;
    @MockBean com.delta.common.security.service.VerificationService codes;
    @MockBean com.delta.common.moderation.TextModerationService moderation;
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
                .andExpect(jsonPath("$.data.reviewCount").value(2))
                .andExpect(jsonPath("$.data.bio").value("简介 ****"))
                .andExpect(jsonPath("$.data.followingCount").value(1))
                .andExpect(jsonPath("$.data.companionDays").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.data.membership.rank").value(3)).andReturn();
        var body = new com.fasterxml.jackson.databind.ObjectMapper().readTree(result.getResponse().getContentAsByteArray())
                .path("data");
        assertThat(body.fieldNames()).toIterable().containsExactlyInAnyOrder("id", "nickname", "avatar", "membership",
                "playerId", "verifiedPlayer", "reviewCount", "joinedAt", "bio", "companionDays", "followingCount",
                "showReviews", "showFollows", "playerCard");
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

    private com.fasterxml.jackson.databind.JsonNode data(String host, String path) throws Exception {
        var bytes = mvc().perform(get(path).with(r -> { r.setServerName(host); return r; }))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray();
        return new com.fasterxml.jackson.databind.ObjectMapper().readTree(bytes).get("data");
    }

    @Test
    void visiblePagesAllowlistMaskAndFilterBeforePaging() throws Exception {
        String base = "/app/users/" + ID;
        var page = data(HOST_A, base + "/reviews?pageSize=1&pageNum=1");
        assertThat(page.get("total").asLong()).isEqualTo(2);
        assertThat(page.get("rows").size()).isEqualTo(1);
        var review = page.at("/rows/0");
        assertThat(review.fieldNames()).toIterable().containsExactlyInAnyOrder("id","rating","content","images",
                "createdAt","productId","productName","playerId","playerNickname");
        assertThat(review.get("id").asText()).isEqualTo("6");
        assertThat(review.get("content").asText()).isEqualTo("好评 ****");
        assertThat(review.get("rating").asInt()).isEqualTo(5);
        assertThat(review.get("createdAt").asText()).isEqualTo("2026-11-23");
        assertThat(review.get("productId").asText()).isEqualTo("81");
        assertThat(review.get("productName").asText()).isEqualTo("公开商品");
        assertThat(review.get("playerId").asText()).isEqualTo(PLAYER);
        assertThat(review.at("/images/0").asText()).isEqualTo(PUBLIC_AVATAR);
        assertThat(review.get("images").size()).isEqualTo(1);
        var second = data(HOST_A, base + "/reviews?pageSize=1&pageNum=2").at("/rows/0");
        assertThat(second.get("id").asText()).isEqualTo("1");
        assertThat(second.path("productId").isNull()).isTrue();
        assertThat(second.path("playerId").isNull()).isTrue();
        assertThat(data(HOST_A, base + "/reviews?pageSize=1&pageNum=3").get("rows").size()).isZero();
        var follows = data(HOST_A, base + "/follows");
        assertThat(follows.get("total").asInt()).isEqualTo(1);
        var card = follows.at("/rows/0");
        assertThat(card.fieldNames()).toIterable().containsExactlyInAnyOrder(
                "playerId","nickname","avatar","onlineStatus","levelName","avgRating");
        assertThat(card).isEqualTo(data(HOST_A, HOME).get("playerCard"));
        assertThat(card.get("nickname").asText()).isEqualTo("打手 ****");
        assertThat(card.get("onlineStatus").asBoolean()).isTrue();
        for (String tab : List.of("reviews","follows")) {
            var otherTenant = data(HOST_B, base + "/" + tab);
            assertThat(otherTenant.get("total").asInt()).isZero();
            mvc().perform(get("/app/users/5/" + tab).with(r -> { r.setServerName(HOST_A); return r; }))
                    .andExpect(status().isNotFound());
        }
    }

    @Test
    void privacySwitchesIndependentlySuppressCountsAndRowsAndDirectoryOffHidesCards() throws Exception {
        var db = application.getBean(JdbcTemplate.class);
        String base = "/app/users/" + ID;
        try {
            for (int reviews : List.of(0,1)) {
                int follows = 1 - reviews;
                TenantContext.runAs("site-a", () -> db.update("UPDATE `user` SET public_show_reviews=?,public_show_follows=? WHERE id=?",
                        reviews, follows, Long.valueOf(ID)));
                var home = data(HOST_A, HOME);
                assertThat(home.get("showReviews").asBoolean()).isEqualTo(reviews == 1);
                assertThat(home.get("showFollows").asBoolean()).isEqualTo(follows == 1);
                assertThat(home.get("reviewCount").asInt()).isEqualTo(reviews * 2);
                assertThat(home.get("followingCount").asInt()).isEqualTo(follows);
                var hidden = data(HOST_A, base + (reviews == 0 ? "/reviews" : "/follows"));
                assertThat(hidden.get("total").asInt()).isZero();
                assertThat(hidden.get("rows").size()).isZero();
            }
            TenantContext.runAs("site-a", () -> {
                db.update("UPDATE `user` SET public_show_follows=1 WHERE id=?",Long.valueOf(ID));
                db.update("INSERT INTO sys_config VALUES('player.directory.enabled','false')");
            });
            var home = data(HOST_A, HOME);
            assertThat(home.get("playerCard").isNull()).isTrue();
            assertThat(home.get("followingCount").asInt()).isZero();
            assertThat(data(HOST_A, base + "/follows").get("rows").size()).isZero();
            assertThat(data(HOST_A, base + "/reviews").at("/rows/0/playerId").isNull()).isTrue();
        } finally {
            TenantContext.runAs("site-a", () -> {
                db.update("UPDATE `user` SET public_show_reviews=1,public_show_follows=1 WHERE id=?",Long.valueOf(ID));
                db.update("DELETE FROM sys_config WHERE config_key='player.directory.enabled'");
            });
        }
    }

    @Test
    void onlyTheAuthenticatedOwnerCanChangeProfileAndUnspecifiedFieldsSurvive() throws Exception {
        // Use a separate account so its settings cannot affect public paging fixtures.
        var identity = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                Map.of("userId", Long.valueOf(A_ONLY_ID), "userType", "USER"), null,
                List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_USER")));
        var auth = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication(identity);
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        var mvc = mvc();
        java.util.function.Function<Object,org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder> update = body -> {
            try {
                return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/user/profile")
                        .with(r -> { r.setServerName(HOST_A); return r; }).contentType("application/json").content(json.writeValueAsBytes(body));
            } catch (java.io.IOException e) { throw new AssertionError(e); }
        };
        // Unknown input keys must never be used as the target identity or as writable entity fields.
        mvc.perform(update.apply(Map.of("id",ID,"bio","  测试　签名\n " ,"publicShowReviews",false)).with(auth))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/user/profile").with(auth).with(r -> { r.setServerName(HOST_A); return r; }))
                .andExpect(jsonPath("$.data.bio").value("测试 签名")).andExpect(jsonPath("$.data.publicShowReviews").value(false))
                .andExpect(jsonPath("$.data.publicShowFollows").value(true));
        String path = "/app/users/" + A_ONLY_ID + "/home";
        assertThat(data(HOST_A, path).get("showReviews").asBoolean()).isFalse();
        assertThat(data(HOST_A, HOME).get("showReviews").asBoolean()).isTrue();
        String limit = "星".repeat(159) + (MySqlTestSupport.enabled("PUBLIC_HOME_MYSQL") ? "🌟" : "星");
        mvc.perform(update.apply(Map.of("bio",limit)).with(auth)).andExpect(jsonPath("$.code").value(200));
        mvc.perform(update.apply(Map.of("bio",limit + "星","publicShowReviews",true)).with(auth)).andExpect(jsonPath("$.code").value(400));
        org.mockito.Mockito.when(moderation.containsSensitiveWord("禁止签名")).thenReturn(true);
        mvc.perform(update.apply(Map.of("bio","禁止签名")).with(auth)).andExpect(jsonPath("$.code").value(400));
        assertThat(data(HOST_A,path).get("bio").asText()).isEqualTo(limit);
        assertThat(data(HOST_A,path).get("showReviews").asBoolean()).isFalse();
        mvc.perform(update.apply(Map.of("bio","　 ","publicShowFollows",false)).with(auth)).andExpect(jsonPath("$.code").value(200));
        assertThat(data(HOST_A,path).get("bio").isNull()).isTrue();
        assertThat(data(HOST_A,path).get("showFollows").asBoolean()).isFalse();
        mvc.perform(update.apply(Map.of("publicShowFollows",true))).andExpect(jsonPath("$.code").value(401));
        mvc.perform(update.apply(Map.of("publicShowFollows",true))
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("staff").roles("ADMIN")))
                .andExpect(jsonPath("$.code").value(403));
        assertThat(data(HOST_A,path).get("showFollows").asBoolean()).isFalse();
    }

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(application)
                .addFilters(new TenantRequestFilter(application.getBean(TenantRegistry.class),
                        new com.fasterxml.jackson.databind.ObjectMapper()))
                .apply(springSecurity()).build();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @org.springframework.transaction.annotation.EnableTransactionManagement
    @Import({SecurityConfig.class, JwtAuthenticationFilter.class, AuthenticationEntryPointImpl.class,
            AccessDeniedHandlerImpl.class, PublicUserHomeController.class, PublicUserHomeService.class,
            CustomerMembershipQuery.class, com.delta.user.controller.UserController.class,
            com.delta.common.exception.GlobalExceptionHandler.class})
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

        @Bean org.springframework.jdbc.datasource.DataSourceTransactionManager transactionManager(JdbcTemplate jdbc) {
            return new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource());
        }

        @Bean JdbcTemplate jdbc() {
            return new JdbcTemplate(new TenantRoutingDataSource(Map.of(
                    "site-a", tenant("site-a", true), "site-b", tenant("site-b", false))));
        }

        private DriverManagerDataSource tenant(String name, boolean primary) {
            var ds = MySqlTestSupport.enabled("PUBLIC_HOME_MYSQL")
                    ? new DriverManagerDataSource(MySqlTestSupport.jdbcUrl(primary ? "home_qa_a" : "home_qa_b"),
                            MySqlTestSupport.username(), MySqlTestSupport.password())
                    : new DriverManagerDataSource("jdbc:h2:mem:public-user-home-" + name + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
            var db = new JdbcTemplate(ds);
            db.execute("CREATE TABLE `user`(id BIGINT PRIMARY KEY,manual_membership_level_id BIGINT,nickname VARCHAR(64),avatar VARCHAR(512),created_at TIMESTAMP,"
                    + "openid VARCHAR(64),status INT,deleted INT,is_guest INT,phone VARCHAR(32),password VARCHAR(128),bio VARCHAR(160),"
                    + "public_show_reviews TINYINT NOT NULL DEFAULT 1,public_show_follows TINYINT NOT NULL DEFAULT 1)");
            db.execute("CREATE TABLE user_profile_review(id BIGINT AUTO_INCREMENT PRIMARY KEY,user_id BIGINT NOT NULL,"
                    + "current_nickname VARCHAR(64),current_avatar VARCHAR(500),requested_nickname VARCHAR(64),requested_avatar VARCHAR(500),"
                    + "status VARCHAR(20) NOT NULL DEFAULT 'PENDING',reviewer_id BIGINT,reviewer_role VARCHAR(20),review_note VARCHAR(255),"
                    + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,reviewed_at TIMESTAMP,updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            db.execute("CREATE TABLE player(id BIGINT PRIMARY KEY,openid VARCHAR(64),status VARCHAR(20),level INT,deleted INT,nickname VARCHAR(64),"
                    + "avatar VARCHAR(512),is_online TINYINT,avg_rating DECIMAL(3,2))");
            db.execute("CREATE TABLE player_level(id INT PRIMARY KEY,status INT,deleted INT,name VARCHAR(32))");
            db.execute("CREATE TABLE review(id BIGINT PRIMARY KEY,user_id BIGINT,deleted INT,anonymous TINYINT DEFAULT 0,created_at TIMESTAMP,"
                    + "rating INT,content VARCHAR(500),images VARCHAR(4096),product_id BIGINT,player_id BIGINT,order_id BIGINT)");
            db.execute("CREATE TABLE product(id BIGINT PRIMARY KEY,name VARCHAR(128),status INT,deleted INT)");
            db.execute("CREATE TABLE player_follow(user_id BIGINT,player_id BIGINT,created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            db.execute("CREATE TABLE sys_config(config_key VARCHAR(64),config_value VARCHAR(512))");
            db.execute("CREATE TABLE `order`(id BIGINT PRIMARY KEY,user_id BIGINT)");
            db.execute("CREATE TABLE payment(order_id BIGINT,status VARCHAR(20),amount DECIMAL,refund_amount DECIMAL,biz_type VARCHAR(20) DEFAULT 'ORDER')");
            db.update("INSERT INTO `user`(id,nickname,avatar,created_at,openid,status,deleted,is_guest,phone,password) VALUES(?,?,?,TIMESTAMP '2026-11-23 14:22:54','fixture-openid',1,0,0,'fixture-phone','fixture-password')",
                    Long.parseLong(ID), primary ? "甲 13900000000" : "乙",
                    primary ? PUBLIC_AVATAR : "/file/site-a/2026/11/20/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb.png");
            db.update("INSERT INTO player_level VALUES(1,?,0,'测试等级')", primary ? 1 : 0);
            db.update("INSERT INTO player VALUES(?,'fixture-openid','ACTIVE',1,0,'打手 13900000000',?,1,4.75)", Long.parseLong(PLAYER), PUBLIC_AVATAR);
            db.update("INSERT INTO player_follow(user_id,player_id) VALUES(?,?)",Long.parseLong(ID),Long.parseLong(PLAYER));
            if (primary) {
                db.update("INSERT INTO sys_config VALUES('membership.enabled','true')");
                db.update("UPDATE `user` SET manual_membership_level_id=? WHERE id=?",
                        com.delta.common.membership.MembershipTierRules.levelId("GOLD"), Long.parseLong(ID));
                db.update("INSERT INTO `user`(id,nickname,status,deleted,is_guest) VALUES(?,'仅 A 租户',1,0,0)",
                        Long.parseLong(A_ONLY_ID));
                db.update("INSERT INTO `user`(id,status,deleted,is_guest) VALUES(2,0,0,0),(3,1,1,0),(4,0,1,0),(5,1,0,1)");
                db.update("INSERT INTO review(id,user_id,deleted,created_at) VALUES(1,?,0,TIMESTAMP '2026-11-23 14:22:55')",
                        Long.parseLong(ID));
                db.update("UPDATE `user` SET bio='简介 13900000000' WHERE id=?",Long.parseLong(ID));
                db.update("INSERT INTO player(id,level,status,deleted) VALUES(8,1,'PENDING',0),(9,1,'ACTIVE',1)");
                db.update("INSERT INTO player_follow(user_id,player_id) VALUES(?,8),(?,9)",Long.parseLong(ID),Long.parseLong(ID));
                db.update("INSERT INTO product VALUES(81,'公开商品',1,0),(82,'下架',0,0)");
                db.update("UPDATE review SET rating=4,product_id=82,player_id=8 WHERE id=1");
                db.update("INSERT INTO review(id,user_id,deleted,anonymous,content) VALUES(2,?,0,1,'anonymous'),"
                        + "(3,?,1,0,'deleted'),(4,77,0,0,'other author')",Long.parseLong(ID),Long.parseLong(ID));
                db.update("INSERT INTO review(id,user_id,deleted,anonymous,created_at,rating,content,images,product_id,player_id,order_id) "
                        + "VALUES(6,?,0,0,TIMESTAMP '2026-11-23 14:22:55',5,'好评 13900000000',?,81,?,10007)",
                        Long.parseLong(ID), PUBLIC_AVATAR + ",/file/private/secret.png," + PUBLIC_AVATAR.replace("site-a","site-b"),Long.parseLong(PLAYER));
            }
            return ds;
        }
    }
}
