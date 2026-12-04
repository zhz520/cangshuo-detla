package com.delta.admin;

import com.delta.common.config.SecurityConfig;
import com.delta.common.redis.service.RedisService;
import com.delta.common.security.filter.JwtAuthenticationFilter;
import com.delta.common.security.handler.AccessDeniedHandlerImpl;
import com.delta.common.security.handler.AuthenticationEntryPointImpl;
import com.delta.common.security.service.TokenService;
import com.delta.common.tenant.*;
import com.delta.common.utils.ProductDetailMedia;
import com.delta.product.controller.CategoryController;
import com.delta.product.controller.ProductController;
import com.delta.product.service.ProductSkuService;
import com.delta.product.service.RecommendCategoryService;
import com.delta.product.service.impl.CategoryServiceImpl;
import com.delta.product.service.impl.ProductServiceImpl;
import com.delta.system.controller.BannerController;
import com.delta.system.controller.SysConfigController;
import com.delta.system.service.impl.BannerServiceImpl;
import com.delta.system.service.impl.SysConfigServiceImpl;
import com.delta.user.controller.PublicBootstrapController;
import com.delta.user.service.PublicBootstrapService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = PublicBootstrapIntegrationTest.Config.class, properties = {
        "spring.profiles.active=test", "spring.sql.init.mode=never", "tenant.enabled=true", "tenant.registry-file=",
        "management.health.defaults.enabled=false", "springdoc.api-docs.enabled=false"
})
@AutoConfigureMockMvc
class PublicBootstrapIntegrationTest {
    private static final String HOME = "/public/bootstrap";
    private static final String A = "alpha.bootstrap.test", B = "beta.bootstrap.test";

    @Configuration
    @EnableAutoConfiguration(exclude = {RedisAutoConfiguration.class, UserDetailsServiceAutoConfiguration.class},
            excludeName = "com.alibaba.druid.spring.boot3.autoconfigure.DruidDataSourceAutoConfigure")
    @MapperScan({"com.delta.product.mapper", "com.delta.system.mapper"})
    @Import({PublicBootstrapController.class, PublicBootstrapService.class, ProductController.class,
            CategoryController.class, BannerController.class, SysConfigController.class, ProductServiceImpl.class,
            CategoryServiceImpl.class, BannerServiceImpl.class, SysConfigServiceImpl.class, ProductSkuService.class,
            TenantRegistry.class, TenantRequestFilter.class, SecurityConfig.class, JwtAuthenticationFilter.class,
            AuthenticationEntryPointImpl.class, AccessDeniedHandlerImpl.class})
    static class Config {
        @Bean TenantProperties tenantProperties() {
            var properties = new TenantProperties();
            properties.setEnabled(true);
            Map.of("alpha", A, "beta", B, "inactive", "closed.bootstrap.test").forEach((id, host) -> {
                var tenant = new TenantProperties.Tenant();
                tenant.setHosts(List.of(host));
                tenant.setActive(!id.equals("inactive"));
                properties.getTenants().put(id, tenant);
            });
            return properties;
        }

        @Bean TenantRoutingDataSource dataSource() {
            return new TenantRoutingDataSource(Map.of("alpha", database(), "beta", database()));
        }

        private static JdbcDataSource database() {
            var db = new JdbcDataSource();
            db.setURL("jdbc:h2:mem:bootstrap_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
            return db;
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @MockBean RedisService redis;
    @MockBean TokenService tokens;
    @MockBean RecommendCategoryService recommendGroups;
    @SpyBean ProductSkuService skuPrices;

    @BeforeEach void setup() {
        for (String id : List.of("alpha", "beta")) TenantContext.runAs(id, () -> {
            new ResourceDatabasePopulator(new ClassPathResource("public-bootstrap-schema.sql")).execute(jdbc.getDataSource());
            jdbc.update("INSERT INTO sys_config(config_key,config_value) VALUES ('site_name',?),('site.staff_web_url',?),"
                    + "('site_subtitle','subtitle'),('site_logo','/logo'),('site_admin_title','title'),"
                    + "('auth.age_confirmation.enabled','true'),('player.deposit_required','false'),"
                    + "('settlement.commission_rate','0.35'),('wx.pay.official-enabled','true'),"
                    + "('wx.pay.official-appid','fixture'),('wx.pay.official-appsecret','not-a-credential'),"
                    + "('wx.pay.official-return-origin','fixture'),('private.test.setting','not-for-clients')", id, "/" + id);
            jdbc.update("""
                    INSERT INTO banner(id,title,image_url,button_text,link_type,link_value,sort_order,status,start_time,end_time,deleted)
                    VALUES (1,?,'/slide','open','product','1',4,1,NULL,NULL,0),
                           (2,'scheduled','/other',NULL,NULL,NULL,1,1,'2000-01-01','2099-01-01',0),
                           (3,'disabled',NULL,NULL,NULL,NULL,0,0,NULL,NULL,0),
                           (4,'deleted',NULL,NULL,NULL,NULL,0,1,NULL,NULL,1),
                           (5,'expired',NULL,NULL,NULL,NULL,0,1,NULL,'2000-01-01',0),
                           (6,'future',NULL,NULL,NULL,NULL,0,1,'2099-01-01',NULL,0)
                    """, id);
            jdbc.update("""
                    INSERT INTO category(id,parent_id,name,icon,icon_size,sort_order,status,deleted)
                    VALUES (1,NULL,?,'/icon',56,2,1,0),(2,0,'leaf',NULL,64,1,1,0),
                           (3,1,'child',NULL,56,0,1,0),(4,2,'disabled-child',NULL,56,0,0,0),
                           (5,2,'deleted-child',NULL,56,0,1,1),(6,NULL,'disabled',NULL,56,0,0,0),
                           (7,0,'deleted',NULL,56,0,1,1),(8,9,'orphan',NULL,56,0,1,0)
                    """, id);
            for (int i = 1; i <= 22; i++) {
                jdbc.update("""
                        INSERT INTO product(id,name,subtitle,cover_image,price,sort_order,status,is_recommend,detail,commission_rate)
                        VALUES (?,?,?,'/cover',99,?,1,1,'detail-only text',0.25)
                        """, i, id + "-" + i, "subtitle " + i, i <= 3 ? 0 : 1);
            }
            jdbc.update("""
                    INSERT INTO product(id,name,status,is_recommend,sort_order,deleted)
                    VALUES (23,'draft',0,1,-1,0),(24,'ordinary',1,0,-1,0),(25,'deleted',1,1,-1,1)
                    """);
            jdbc.update("""
                    INSERT INTO product_sku(product_id,price,enabled,available_stock)
                    VALUES (1,?,TRUE,3),(1,80,TRUE,1),(1,0.01,FALSE,10),(1,0.02,TRUE,0),
                           (2,3,TRUE,0),(2,2,FALSE,9)
                    """, id.equals("alpha") ? 18 : 25);
        });
    }

    @AfterEach void noTenantOrCacheLeak() {
        assertThat(TenantContext.currentIdOrNull()).isNull();
        verifyNoInteractions(redis);
    }

    private static MockHttpServletRequestBuilder read(String host, String path) {
        // MockMvc only. /api is the public mount, not part of the Spring security matcher.
        return get("https://" + host + "/api" + path).contextPath("/api");
    }

    private JsonNode data(MockHttpServletRequestBuilder request) throws Exception {
        byte[] result = mvc.perform(request).andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsByteArray();
        return json.readTree(result).required("data");
    }

    private JsonNode home(String host) throws Exception {
        byte[] result = mvc.perform(read(host, HOME)).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store")).andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsByteArray();
        return json.readTree(result).required("data");
    }

    private static List<String> fields(JsonNode object) {
        List<String> names = new ArrayList<>();
        object.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static List<Integer> ids(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false).map(item -> item.required("id").intValue()).toList();
    }

    @Test void preservesFullPublicSiteProjectionWithoutCredentialsOrAdministrativeMetadata() throws Exception {
        var snapshot = home(A);
        assertThat(fields(snapshot)).containsExactlyInAnyOrder("site", "banners", "categories", "products");
        var site = snapshot.required("site");
        assertThat(site).isEqualTo(data(read(A, "/system/config/site")));
        assertThat(fields(site)).containsExactlyInAnyOrder("site_name", "site_subtitle", "site_logo", "site_admin_title", "site_font_family",
                "banner_image_fit", "banner_aspect_ratio", "banner_transition", "banner_autoplay", "banner_interval_ms",
                "banner_loop", "banner_indicators_visible",
                "site.staff_web_url", "player_commission_rate", "player_deposit_required", "player_deposit_mode",
                "player_deposit_amount", "order_purchase_enabled", "order_contact_purchase_enabled", "order_guest_checkout_enabled",
                "player_directory_enabled", "wx_pay_enabled", "wx_pay_miniapp_enabled", "wx_pay_h5_enabled", "wx_pay_official_enabled",
                "chat_sms_remind_enabled", "age_confirmation_enabled", "notice_popup_every_visit", "tech_support_text", "tech_support_url", "staff_web_url",
                "customer_web_url", "customer_service_mode", "customer_service_external_url", "customer_service_home_icon_visible",
                "identity_prompt_mode", "order_cooperation_enabled", "coupon_issue_enabled", "coupon_redeem_enabled",
                ProductDetailMedia.PUBLIC_KEY, ProductDetailMedia.CARD_PUBLIC_KEY);
        assertThat(site.path("player_commission_rate").textValue()).isEqualTo("35");
        assertThat(site.path("player_deposit_mode").textValue()).isEqualTo("NONE");
        assertThat(site.path("age_confirmation_enabled").textValue()).isEqualTo("true");
        assertThat(site.path("wx_pay_official_enabled").textValue()).isEqualTo("true");
        assertThat(site.path(ProductDetailMedia.PUBLIC_KEY).textValue()).isEqualTo(ProductDetailMedia.DEFAULT);
        assertThat(snapshot.toString()).doesNotContain("not-a-credential", "not-for-clients", "detail-only text");
        TenantContext.runAs("alpha", () -> jdbc.update("UPDATE sys_config SET config_value=? WHERE config_key=?",
                " \t ", "wx.pay.official-appsecret"));
        assertThat(home(A).at("/site/wx_pay_official_enabled").textValue()).isEqualTo("false");
    }

    @Test void agePolicyReadsOnlyTheSelectedTenantAndRemainsLive() throws Exception {
        String policy = "/system/config/site";
        String ageKey = "auth.age_confirmation.enabled";
        TenantContext.runAs("beta", () -> jdbc.update("UPDATE sys_config SET config_value='false' WHERE config_key=?", ageKey));

        for (String host : List.of(A, B)) {
            var request = read(host, policy).param("view", "age-confirmation").header("X-Tenant-Id", "beta");
            var response = mvc.perform(request).andExpect(status().isOk())
                    .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                    .andReturn().getResponse();
            assertThat(json.readTree(response.getContentAsByteArray()).required("data"))
                    .isEqualTo(json.readTree("{\"age_confirmation_enabled\":\"" + host.equals(A) + "\"}"));
        }
        TenantContext.runAs("alpha", () -> jdbc.update("DELETE FROM sys_config WHERE config_key=?", ageKey));
        assertThat(data(read(A, policy).param("view", "age-confirmation")).path("age_confirmation_enabled").textValue())
                .isEqualTo("false");
        assertThat(data(read(A, policy).param("view", "other")).path("site_name").textValue()).isEqualTo("alpha");
        mvc.perform(read("unknown.bootstrap.test", policy).param("view", "age-confirmation"))
                .andExpect(status().isNotFound());
    }

    @Test void fontsAreTenantScopedAndInvalidStoredValuesFallBack() throws Exception {
        TenantContext.runAs("alpha", () -> jdbc.update("INSERT INTO sys_config(config_key,config_value) VALUES ('site_font_family','source-han-sans-heavy'),('banner_image_fit','contain'),('banner_interval_ms','15000')"));
        assertThat(home(A).at("/site/site_font_family").asText()).isEqualTo("source-han-sans-heavy");
        assertThat(home(A).at("/site/banner_interval_ms").asText()).isEqualTo("15000");
        assertThat(home(A).at("/site/banner_image_fit").asText()).isEqualTo("contain");
        assertThat(home(B).at("/site/banner_image_fit").asText()).isEqualTo("cover");
        assertThat(data(read(B, "/system/config/site")).path("site_font_family").asText()).isEqualTo("system");
        TenantContext.runAs("alpha", () -> jdbc.update("UPDATE sys_config SET config_value='unlisted' WHERE config_key='site_font_family'"));
        assertThat(home(A).at("/site/site_font_family").asText()).isEqualTo("system");
    }

    @Test void detailMediaDefaultDoesNotCrossTenantBoundaries() throws Exception {
        String original = "{\"mode\":\"original\"}";
        TenantContext.runAs("alpha", () -> jdbc.update("INSERT INTO sys_config(config_key,config_value) VALUES (?,?)",
                ProductDetailMedia.SITE_KEY, original));
        assertThat(data(read(A, "/system/config/site")).path(ProductDetailMedia.PUBLIC_KEY).textValue()).isEqualTo(original);
        assertThat(data(read(B, "/system/config/site")).path(ProductDetailMedia.PUBLIC_KEY).textValue())
                .isEqualTo(ProductDetailMedia.DEFAULT);
        assertThat(home(A).at("/site/" + ProductDetailMedia.PUBLIC_KEY).textValue()).isEqualTo(original);
    }

    @Test void cardMediaUsesOnlyTheCurrentTenantAndNeverProjectsInvalidValues() throws Exception {
        String contain = "{\"mode\":\"contain\"}";
        String fill = "{\"mode\":\"fill\"}";
        TenantContext.runAs("alpha", () -> {
            jdbc.update("INSERT INTO sys_config(config_key,config_value) VALUES (?,?)", ProductDetailMedia.CARD_SITE_KEY, contain);
            jdbc.update("UPDATE product SET card_media=? WHERE id=3", fill);
        });
        assertThat(home(A).at("/site/" + ProductDetailMedia.CARD_PUBLIC_KEY).textValue()).isEqualTo(contain);
        assertThat(home(B).at("/site/" + ProductDetailMedia.CARD_PUBLIC_KEY).textValue()).isEqualTo(ProductDetailMedia.DEFAULT);
        assertThat(home(A).at("/products/0/cardMedia").textValue()).isEqualTo(fill);
        assertThat(home(B).at("/products/0/cardMedia").textValue()).isNull();
        TenantContext.runAs("alpha", () -> jdbc.update("UPDATE product SET card_media=? WHERE id=3", "{\"mode\":\"fill\",\"css\":\"bad\"}"));
        assertThat(home(A).at("/products/0/cardMedia").textValue()).isNull();
        assertThat(data(read(A, "/product/recommend")).at("/0/cardMedia").textValue()).isNull();
    }

    @Test void onlyActiveBannersAndRootsWithAPublishedDirectChildFlagAreProjected() throws Exception {
        var snapshot = home(A);
        var banners = snapshot.required("banners");
        assertThat(ids(banners)).containsExactly(2, 1).isEqualTo(ids(data(read(A, "/system/banner/active"))));
        assertThat(fields(banners.get(1))).containsExactlyInAnyOrder("id", "imageUrl", "title", "subtitle", "buttonText", "linkType", "linkValue");
        assertThat(banners.get(1).path("linkValue").textValue()).isEqualTo("1");
        var roots = snapshot.required("categories");
        var tree = data(read(A, "/product/category/tree"));
        assertThat(ids(roots)).containsExactly(2, 1).isEqualTo(ids(tree));
        for (int i = 0; i < roots.size(); i++) {
            assertThat(fields(roots.get(i))).containsExactlyInAnyOrder("id", "name", "icon", "iconSize", "iconRadiusEnabled", "iconRadius", "hasChildren");
            assertThat(roots.get(i).required("hasChildren").booleanValue()).isEqualTo(!tree.get(i).required("children").isEmpty());
        }
        assertThat(roots.at("/0/hasChildren").booleanValue()).isFalse();
        assertThat(roots.at("/1/hasChildren").booleanValue()).isTrue();
        assertThat(roots.at("/1/iconSize").intValue()).isEqualTo(56);
    }

    @Test void categorySizeRoundTripsThroughAdminWritesAndBothPublicReads() throws Exception {
        String path = "https://" + A + "/api/product/category";
        mvc.perform(request(HttpMethod.PUT, path).contextPath("/api")).andExpect(status().isUnauthorized());
        mvc.perform(request(HttpMethod.PUT, path).contextPath("/api").with(user("visitor").roles("USER")))
                .andExpect(status().isForbidden());

        mvc.perform(request(HttpMethod.POST, path).contextPath("/api").with(user("editor").roles("ADMIN"))
                        .contentType("application/json").content("""
                            {"id":90,"name":"size-fixture","icon":"/fixture.svg","sortOrder":-1,"status":1,"iconSize":24}
                            """))
                .andExpect(jsonPath("$.code").value(200));
        for (int[] pair : new int[][]{{24,24}, {37,37}, {80,80}, {81,80}, {12,24}}) {
            mvc.perform(request(HttpMethod.PUT, path).contextPath("/api").with(user("editor").roles("ADMIN"))
                            .contentType("application/json").content("{\"id\":90,\"iconSize\":" + pair[0] + "}"))
                    .andExpect(jsonPath("$.code").value(200));
            TenantContext.runAs("alpha", () -> assertThat(jdbc.queryForObject(
                    "SELECT icon_size FROM category WHERE id=90", Integer.class)).isEqualTo(pair[1]));
            for (String endpoint : List.of("/product/category/all", "/product/category/tree", "/product/category/list")) {
                assertThat(data(read(A, endpoint)).at("/0/iconSize").intValue()).isEqualTo(pair[1]);
            }
            assertThat(home(A).at("/categories/0/iconSize").intValue()).isEqualTo(pair[1]);
        }
        // A status-only update keeps the stored size, not a form default.
        mvc.perform(request(HttpMethod.PUT, path).contextPath("/api").with(user("editor").roles("ADMIN"))
                        .contentType("application/json").content("{\"id\":90,\"status\":0}"))
                .andExpect(jsonPath("$.code").value(200));
        assertThat(data(read(A, "/product/category/all")).at("/0/iconSize").intValue()).isEqualTo(24);
        assertThat(ids(data(read(A, "/product/category/tree")))).doesNotContain(90);
        assertThat(ids(home(A).required("categories"))).doesNotContain(90);
        assertThat(ids(data(read(B, "/product/category/all")))).doesNotContain(90);
    }

    @Test void categoryCornerEditsPreserveOmissionsAndAllowExplicitProportionalReset() throws Exception {
        String path = "https://" + A + "/api/product/category";
        for (String body : List.of("{\"id\":2,\"iconRadiusEnabled\":false,\"iconRadius\":14}", "{\"id\":2,\"iconSize\":60}")) {
            mvc.perform(request(HttpMethod.PUT,path).contextPath("/api").with(user("editor").roles("ADMIN"))
                            .contentType("application/json").content(body)).andExpect(jsonPath("$.code").value(200));
            var root = home(A).at("/categories/0");
            assertThat(root.path("iconRadiusEnabled").asBoolean(true)).isFalse();
            assertThat(root.path("iconRadius").asInt()).isEqualTo(14);
        }
        mvc.perform(request(HttpMethod.PUT,path).contextPath("/api").with(user("editor").roles("ADMIN"))
                        .contentType("application/json").content("{\"id\":2,\"iconRadiusEnabled\":true,\"iconRadius\":null}"))
                .andExpect(jsonPath("$.code").value(200));
        var root = home(A).at("/categories/0");
        assertThat(root.required("iconRadiusEnabled").booleanValue()).isTrue();
        assertThat(root.required("iconRadius").isNull()).isTrue();
    }

    @Test void recommendationsUseTheSameOrderedTwentyAndLiveSkuSemantics() throws Exception {
        var cards = home(A).required("products");
        var legacy = data(read(A, "/product/recommend"));
        assertThat(ids(cards)).containsExactly(3, 2, 1, 22, 21, 20, 19, 18, 17, 16, 15, 14, 13, 12, 11, 10, 9, 8, 7, 6)
                .isEqualTo(ids(legacy));
        for (int i = 0; i < cards.size(); i++) {
            var card = cards.get(i);
            assertThat(fields(card)).containsExactlyInAnyOrder("id", "name", "subtitle", "coverImage", "price", "skuRequired", "skuStartingPrice", "cardMedia", "currentPrice", "showSales", "displaySales");
            for (String field : List.of("id", "name", "subtitle", "coverImage", "price", "skuStartingPrice", "cardMedia")) {
                assertThat(card.path(field)).isEqualTo(legacy.get(i).path(field));
            }
            assertThat(card.path("skuRequired").booleanValue()).isEqualTo(legacy.get(i).path("skuRequired").asBoolean(false));
        }
        assertThat(cards.at("/0/skuRequired").booleanValue()).isFalse();
        assertThat(cards.at("/0/price").decimalValue()).isEqualByComparingTo("99");
        assertThat(cards.at("/1/skuRequired").booleanValue()).isTrue();
        assertThat(cards.at("/1/skuStartingPrice").isNull()).isTrue();
        assertThat(cards.at("/2/skuStartingPrice").decimalValue()).isEqualByComparingTo("18");
        TenantContext.runAs("alpha", () -> {
            jdbc.update("UPDATE product_sku SET price=12.50 WHERE product_id=1 AND price=18");
            jdbc.update("UPDATE product SET price=33 WHERE id=3");
            jdbc.update("UPDATE product SET status=0 WHERE id=2");
        });
        var fresh = home(A).required("products");
        assertThat(ids(fresh)).doesNotContain(2);
        assertThat(fresh.at("/0/price").decimalValue()).isEqualByComparingTo("33");
        assertThat(fresh.at("/1/skuStartingPrice").decimalValue()).isEqualByComparingTo("12.50");
    }

    @Test void hostSelectsEverySectionAndNeitherIdentityNorQueryOverridesTheWindow() throws Exception {
        var a = home(A);
        assertThat(data(read(A, HOME).with(user("fixture-admin").roles("ADMIN"))
                .param("tenantId", "beta").param("limit", "100").param("categoryId", "999").param("orderBy", "price")
                .header("X-Tenant-Id", "beta").header("X-Forwarded-Host", B))).isEqualTo(a);
        var b = home(B);
        for (String field : List.of("/site/site_name", "/banners/1/title", "/categories/1/name", "/products/0/name")) {
            assertThat(a.at(field).textValue()).startsWith("alpha");
            assertThat(b.at(field).textValue()).startsWith("beta");
        }
        assertThat(b.at("/products/2/skuStartingPrice").decimalValue()).isEqualByComparingTo("25");
        assertThat(home(A)).isEqualTo(a);
        mvc.perform(read("unknown.bootstrap.test", HOME).header("X-Forwarded-Host", A))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.data").doesNotExist());
        mvc.perform(read("closed.bootstrap.test", HOME)).andExpect(status().isServiceUnavailable());
    }

    @Test void noSiblingPathOrOtherMethodIsMadeAnonymous() throws Exception {
        for (var method : List.of(HttpMethod.HEAD, HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE)) {
            mvc.perform(request(method, "https://" + A + "/api" + HOME).contextPath("/api")).andExpect(status().isUnauthorized());
        }
        for (String path : List.of("/public/other", HOME + "/", HOME + "/details")) {
            mvc.perform(read(A, path)).andExpect(status().isUnauthorized());
        }
        mvc.perform(read(A, "/public/other").with(user("fixture-guest").roles("GUEST"))).andExpect(status().isForbidden());
    }

    @Test void storefrontAndIntegrationsDoNotExposeWholeNamespaces() throws Exception {
        for (String path : List.of("/app/display/not-registered", "/app/product/1/not-registered",
                "/product/flash-sale/not-registered", "/order/review/product/1/not-registered",
                "/order/review/player/1/not-registered", "/common/wechat/callback",
                "/common/wechat/callback/synthetic/not-registered", "/ws/not-registered")) {
            mvc.perform(read(A, path)).andExpect(status().isUnauthorized());
        }
        for (String path : List.of("/ws/chat", "/user/auth/set-password", "/user/auth/wechat/link-account",
                "/common/wechat/callback/synthetic/not-registered")) {
            mvc.perform(request(HttpMethod.POST, "https://" + A + "/api" + path).contextPath("/api"))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test void skuPricesAreReadOnTheTenantBoundReadOnlyTransaction() throws Exception {
        doAnswer(call -> {
            assertThat(TenantContext.currentIdOrNull()).isEqualTo("alpha");
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            assertThat(TransactionSynchronizationManager.hasResource(jdbc.getDataSource())).isTrue();
            assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
            assertThat(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()).isEqualTo(Connection.TRANSACTION_REPEATABLE_READ);
            return call.callRealMethod();
        }).when(skuPrices).applyPublishedPrices(anyList());

        home(A);
        verify(skuPrices).applyPublishedPrices(anyList());
    }

    @Test void emptyStorefrontHasDefaultsAndEmptyArrays() throws Exception {
        TenantContext.runAs("alpha", () -> {
            jdbc.update("DELETE FROM sys_config");
            jdbc.update("UPDATE category SET status=0");
            jdbc.update("UPDATE banner SET status=0");
            jdbc.update("UPDATE product SET is_recommend=0");
        });
        var snapshot = home(A);
        assertThat(snapshot.at("/site/site_name").isMissingNode()).isTrue();
        assertThat(snapshot.at("/site/order_purchase_enabled").textValue()).isEqualTo("true");
        for (var field : List.of("banners", "categories", "products")) {
            assertThat(snapshot.required(field).isArray()).isTrue();
            assertThat(snapshot.required(field).isEmpty()).isTrue();
        }
        TenantContext.runAs("alpha", () -> assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_config", Integer.class)).isZero());
    }
}
