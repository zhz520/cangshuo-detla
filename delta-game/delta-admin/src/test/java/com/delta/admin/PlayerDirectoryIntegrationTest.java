package com.delta.admin;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.delta.admin.controller.AdminReviewController;
import com.delta.governance.controller.PlayerDirectoryLayoutController;
import com.delta.governance.service.PlayerDirectoryLayoutService;
import com.delta.admin.controller.PlayerReviewController;
import com.delta.common.config.SecurityConfig;
import com.delta.common.exception.GlobalExceptionHandler;
import com.delta.common.security.filter.JwtAuthenticationFilter;
import com.delta.common.security.handler.AccessDeniedHandlerImpl;
import com.delta.common.security.handler.AuthenticationEntryPointImpl;
import com.delta.common.security.service.TokenService;
import com.delta.common.security.service.StaffPermissions;
import com.delta.order.controller.ReviewController;
import com.delta.order.entity.Order;
import com.delta.order.service.OrderService;
import com.delta.order.service.impl.ReviewServiceImpl;
import com.delta.player.controller.PublicPlayerController;
import com.delta.player.service.PlayerWalletService;
import com.delta.player.service.impl.PlayerServiceImpl;
import com.delta.admin.controller.AdminPlayerLevelController;
import com.delta.admin.controller.AdminPlayerController;
import com.delta.player.controller.PlayerController;
import com.delta.player.controller.PublicPlayerChatController;
import com.delta.player.service.PlayerLevelService;
import com.delta.player.service.PlayerDirectoryService;
import com.delta.common.chat.service.ChatSessionService;
import com.delta.common.chat.domain.entity.ChatSession;
import com.delta.common.file.controller.FileController;
import com.delta.common.file.service.FileService;
import com.delta.pay.service.PaymentService;
import com.delta.pay.service.TransactionService;
import com.delta.user.service.UserService;
import com.delta.system.service.SysConfigService;
import com.delta.platform.PlatformService;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes=PlayerDirectoryIntegrationTest.Config.class,properties={
 "spring.profiles.active=test", "spring.datasource.url=jdbc:h2:mem:directory;MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER,LEVEL",
 "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
 "spring.datasource.type=com.zaxxer.hikari.HikariDataSource", "spring.main.allow-bean-definition-overriding=true"
})
@AutoConfigureMockMvc
@Sql(scripts="/directory-schema.sql",config=@org.springframework.test.context.jdbc.SqlConfig(encoding="UTF-8"))
class PlayerDirectoryIntegrationTest {
    @Configuration
    @EnableAutoConfiguration(excludeName={"com.alibaba.druid.spring.boot3.autoconfigure.DruidDataSourceAutoConfigure"})
    @MapperScan({"com.delta.player.mapper","com.delta.order.mapper","com.delta.common.mapper"})
    @Import({AdminPlayerController.class,AdminPlayerLevelController.class,PlayerController.class,PublicPlayerChatController.class,FileController.class,PlayerLevelService.class,PlayerDirectoryService.class,PublicPlayerController.class,PlayerReviewController.class,AdminReviewController.class,ReviewController.class,
            PlayerDirectoryLayoutController.class,PlayerDirectoryLayoutService.class,
            SecurityConfig.class,JwtAuthenticationFilter.class,AuthenticationEntryPointImpl.class,AccessDeniedHandlerImpl.class,
            com.delta.admin.config.StaffPermissionConfig.class,
            GlobalExceptionHandler.class,PlayerServiceImpl.class,ReviewServiceImpl.class,
            com.delta.common.membership.CustomerMembershipQuery.class})
    static class Config {
        @Bean MybatisPlusInterceptor pagination() {
            MybatisPlusInterceptor plugin=new MybatisPlusInterceptor();
            plugin.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL)); return plugin;
        }
    }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @MockBean com.delta.common.tenant.TenantRegistry tenants;
    @MockBean TokenService tokens;
    @MockBean PlayerWalletService wallets;
    @MockBean OrderService orders;
    @MockBean ChatSessionService sessions;
    @MockBean FileService files;
    @MockBean com.delta.common.security.service.RateLimitService limits;
    @MockBean PaymentService payments;
    @MockBean TransactionService transactions;
    @MockBean UserService users;
    @MockBean SysConfigService configs;
    @MockBean PlatformService platform;
    @MockBean(name = "staffPermissions") StaffPermissions permissions;
    @MockBean com.delta.player.service.PlayerGovernanceService governance;
    @MockBean com.delta.system.service.FeatureAuditService featureAudit;
    @MockBean com.delta.player.service.PlayerDepositService playerDeposits;
    @MockBean com.delta.system.service.AdminService admins;

    @org.junit.jupiter.api.BeforeEach
    void authenticatedReviewerFixture() {
        jdbc.execute("ALTER TABLE review ADD anonymous TINYINT NOT NULL DEFAULT 0");
        jdbc.execute("ALTER TABLE review ADD display_nickname VARCHAR(100)");
        jdbc.execute("ALTER TABLE player ADD review_count INT NOT NULL DEFAULT 0");
        jdbc.execute("ALTER TABLE product ADD name VARCHAR(100)");
        jdbc.execute("ALTER TABLE product ADD deleted TINYINT NOT NULL DEFAULT 0");
        jdbc.update("UPDATE player SET review_count=1 WHERE id=1");
        jdbc.update("DELETE FROM sys_config WHERE config_key IN ('site_logo','membership.enabled')");
        jdbc.update("INSERT INTO sys_config(config_key,config_value) VALUES('site_logo','/logo.png')");
        jdbc.execute("CREATE TABLE IF NOT EXISTS payment(order_id BIGINT,status VARCHAR(20),amount DECIMAL,refund_amount DECIMAL,biz_type VARCHAR(20) DEFAULT 'ORDER')");
        var actor = new com.delta.system.entity.Admin();
        actor.setId(1L);
        actor.setStatus(1);
        actor.setNickname("审核测试员");
        when(admins.getById(1L)).thenReturn(actor);
    }

    private RequestPostProcessor role(String role,long id) {
        return authentication(new UsernamePasswordAuthenticationToken(Map.of("userId",id,"userType",role),null,
                List.of(new SimpleGrantedAuthority("ROLE_"+role))));
    }

    @Test void directoryFiltersLevelsAndNeverPublishesPrivateFields() throws Exception {
        mvc.perform(get("/app/players").param("level","2")).andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(1));
        mvc.perform(get("/app/players/levels")).andExpect(jsonPath("$.data[0]").value(2)).andExpect(jsonPath("$.data[1]").value(1));
        mvc.perform(get("/app/players/1")).andExpect(jsonPath("$.data.introduction").value("擅长团队协作"))
                .andExpect(jsonPath("$.data.phone").doesNotExist()).andExpect(jsonPath("$.data.realName").doesNotExist())
                .andExpect(jsonPath("$.data.openid").doesNotExist()).andExpect(jsonPath("$.data.balance").doesNotExist());
        mvc.perform(get("/app/players/2")).andExpect(jsonPath("$.code").value(404));
    }
    @Test void licensedLayoutSelectionFallsBackToGridWhenFeatureIsDisabled() throws Exception {
        jdbc.update("INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group) VALUES(?,?,?,?,?)",
                "player.directory.layout", "打手列表布局", "list", "text", "打手与审核");
        when(platform.featureEnabled("player_directory_layouts", "localhost")).thenReturn(false, true);
        when(permissions.allowed("system.manage")).thenReturn(true);
        mvc.perform(get("/app/players/layout")).andExpect(jsonPath("$.data.layout").value("grid"))
                .andExpect(jsonPath("$.data.licensed").value(false));
        mvc.perform(get("/app/players/layout")).andExpect(jsonPath("$.data.layout").value("list"))
                .andExpect(jsonPath("$.data.licensed").value(true));
        mvc.perform(put("/admin/player-layout").with(role("ADMIN", 1)).contentType("application/json")
                .content("{\"layout\":\"compact\"}")).andExpect(jsonPath("$.data.layout").value("compact"));
        mvc.perform(get("/app/players/layout")).andExpect(jsonPath("$.data.layout").value("compact"));
        mvc.perform(put("/admin/player-layout").with(role("ADMIN", 1)).contentType("application/json")
                .content("{\"layout\":\"unknown\"}")).andExpect(jsonPath("$.code").value(400));
    }

    @Test void layoutSettingsRequireAdminGrantAndDomainEntitlementForReadsAndWrites() throws Exception {
        String path = "/admin/player-layout";
        String body = "{\"layout\":\"list\"}";
        when(permissions.allowed("system.manage")).thenReturn(true);
        for (String role : List.of("CS", "USER", "PLAYER")) {
            mvc.perform(get(path).with(role(role, 1))).andExpect(jsonPath("$.code").value(403));
            mvc.perform(put(path).with(role(role, 1)).contentType("application/json").content(body))
                    .andExpect(jsonPath("$.code").value(403));
        }
        when(permissions.allowed("system.manage")).thenReturn(false);
        mvc.perform(get(path).with(role("ADMIN", 1))).andExpect(jsonPath("$.code").value(403));
        mvc.perform(put(path).with(role("ADMIN", 1)).contentType("application/json").content(body))
                .andExpect(jsonPath("$.code").value(403));

        when(permissions.allowed("system.manage")).thenReturn(true);
        org.mockito.Mockito.doThrow(new com.delta.common.exception.BusinessException(403, "未授权"))
                .when(platform).requireFeature("player_directory_layouts", "unlicensed.test");
        RequestPostProcessor deniedDomain = request -> { request.setServerName("unlicensed.test"); return request; };
        mvc.perform(get(path).with(deniedDomain).with(role("ADMIN", 1))).andExpect(jsonPath("$.code").value(403));
        mvc.perform(put(path).with(deniedDomain).with(role("ADMIN", 1)).contentType("application/json").content(body))
                .andExpect(jsonPath("$.code").value(403));
        mvc.perform(get(path).with(role("ADMIN", 1))).andExpect(jsonPath("$.data.layout").value("grid"));
    }

    @Test
    void userCanReadOnlyCheckTheirPlayerApplicationWithoutPlayerToken() throws Exception {
        com.delta.user.entity.User user = new com.delta.user.entity.User();
        user.setId(7L);
        user.setOpenid("private-openid");
        user.setNickname("普通用户");
        when(users.getById(7L)).thenReturn(user);

        mvc.perform(get("/player/apply/status").with(role("USER", 7)))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.registered").value(true))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.nickname").doesNotExist())
                .andExpect(jsonPath("$.data.openid").doesNotExist());
        mvc.perform(get("/player/apply/status").with(role("PLAYER", 1)))
                .andExpect(jsonPath("$.code").value(403));
        mvc.perform(get("/player/profile").with(role("USER", 7)))
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test void historicalReviewsDefaultPublicAndAnonymousOnlyShowsSiteLogo() throws Exception {
        jdbc.update("UPDATE `user` SET nickname=? WHERE id=7", "体验客户 13900000000");
        jdbc.update("INSERT INTO sys_config(config_key,config_value) VALUES('membership.enabled','true')");
        jdbc.update("UPDATE `user` SET manual_membership_level_id=? WHERE id=7",
                com.delta.common.membership.MembershipTierRules.levelId("GOLD"));
        jdbc.update("UPDATE review SET images='/file/legacy-identifiable' WHERE id=9");
        for (String path : List.of("/app/players/1/reviews", "/order/review/player/1", "/order/review/product/11")) {
            mvc.perform(get(path)).andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.records[0].anonymous").value(false))
                    .andExpect(jsonPath("$.data.records[0].userId").value("7"))
                    .andExpect(jsonPath("$.data.records[0].userNickname").value("体验客户 ****"))
                    .andExpect(jsonPath("$.data.records[0].userAvatar").value("/logo.png"))
                    .andExpect(jsonPath("$.data.records[0].customerMembership.code").value("GOLD"))
                    .andExpect(jsonPath("$.data.records[0].orderId").doesNotExist());
        }
        jdbc.update("UPDATE review SET anonymous=1 WHERE id=9");
        for (String path : List.of("/app/players/1/reviews", "/order/review/player/1", "/order/review/product/11")) {
            mvc.perform(get(path)).andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.records[0].anonymous").value(true))
                    .andExpect(jsonPath("$.data.records[0].userNickname").value("匿名用户"))
                    .andExpect(jsonPath("$.data.records[0].userAvatar").value("/logo.png"))
                    .andExpect(jsonPath("$.data.records[0].userId").doesNotExist())
                    .andExpect(jsonPath("$.data.records[0].customerMembership").doesNotExist())
                    .andExpect(jsonPath("$.data.records[0].createdAt").doesNotExist())
                    .andExpect(jsonPath("$.data.records[0].images").doesNotExist())
                    .andExpect(jsonPath("$.data.records[0].orderId").doesNotExist());
        }
    }

    @Test void submissionStoresDefaultFalseAndExplicitAnonymousWithoutReceipts() throws Exception {
        for (int i = 0; i < 3; i++) {
            long orderId = 100L + i;
            Order order = new Order();
            order.setId(orderId); order.setUserId(7L); order.setPlayerId(1L);
            order.setProductId(11L); order.setStatus("CONFIRMED");
            when(orders.getOne(any())).thenReturn(order);
            String flag = i == 0 ? "" : ",\"anonymous\":" + (i == 2);
            mvc.perform(post("/order/review").with(role("USER",7)).contentType("application/json")
                        .content("{\"orderId\":" + orderId + ",\"rating\":5,\"content\":\"配合很好\"" + flag + "}"))
                    .andExpect(jsonPath("$.code").value(200));
            assertThat(jdbc.queryForObject("SELECT anonymous FROM review WHERE order_id=?", Integer.class, orderId))
                    .isEqualTo(i == 2 ? 1 : 0);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM operation_log WHERE operation='PUBLISH_AUTHOR'", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT review_count FROM player WHERE id=1", Integer.class)).isEqualTo(4);
        mvc.perform(get("/order/review/product/11")).andExpect(jsonPath("$.data.total").value(4))
                .andExpect(jsonPath("$.data.records[?(@.anonymous == false)].userId")
                        .value(org.hamcrest.Matchers.contains("7","7","7")))
                .andExpect(jsonPath("$.data.records[?(@.anonymous == true)].userId").isEmpty());
    }

    @Test void adminAndCsCanManageReviewsAndMoveBothCachedRatings() throws Exception {
        jdbc.update("INSERT INTO product(id,name) VALUES(12,'第二个商品')");
        String paths = "/file/2026/11/20/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.png,"
                + "/file/2026/11/20/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb.jpg";
        String body = """
                {"productId":11,"playerId":1,"displayNickname":"运营展示名","rating":2,
                 "content":"合成评价-100%%","images":"[\\"%s\\",\\"%s\\"]","createdAt":"2026-11-20T12:34:56"}
                """.formatted((Object[]) paths.split(","));
        for (String denied : List.of("USER","PLAYER")) {
            mvc.perform(get("/admin/review/list").with(role(denied,7)))
                    .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(403));
            mvc.perform(get("/admin/review/references").param("kind","product").with(role(denied,7)))
                    .andExpect(status().isForbidden());
            mvc.perform(post("/admin/review").with(role(denied,7)).contentType("application/json").content(body))
                    .andExpect(jsonPath("$.code").value(403));
            mvc.perform(put("/admin/review/9").with(role(denied,7)).contentType("application/json").content(body))
                    .andExpect(jsonPath("$.code").value(403));
            mvc.perform(delete("/admin/review/9").with(role(denied,7))).andExpect(jsonPath("$.code").value(403));
            mvc.perform(post("/admin/review/batch-delete").with(role(denied,7)).contentType("application/json")
                            .content("{\"ids\":[9]}")).andExpect(status().isForbidden());
        }
        org.mockito.Mockito.doThrow(new com.delta.common.exception.BusinessException(403, "no broader grants"))
                .when(permissions).require("system.manage");
        for (String staff : List.of("ADMIN","CS")) {
            mvc.perform(get("/admin/review/references").with(role(staff,7)).param("kind","product").param("keyword","12"))
                    .andExpect(jsonPath("$.data[0].id").value("12"))
                    .andExpect(jsonPath("$.data[0].name").value("第二个商品"));
            mvc.perform(get("/admin/review/references").with(role(staff,7)).param("kind","user").param("keyword","7"))
                    .andExpect(jsonPath("$.data[0].id").value("7"))
                    .andExpect(jsonPath("$.data[0].phone").doesNotExist());
            mvc.perform(post("/admin/review").with(role(staff,7)).contentType("application/json").content(body))
                    .andExpect(jsonPath("$.code").value(200));
            Long id = jdbc.queryForObject("SELECT MAX(id) FROM review", Long.class);
            assertThat(jdbc.queryForObject("SELECT order_id FROM review WHERE id=?", Long.class, id)).isNegative();
            assertThat(jdbc.queryForObject("SELECT user_id FROM review WHERE id=?", Long.class, id)).isZero();
            assertRatings("player",1,2,3);
            assertRatings("product",11,2,3);
            mvc.perform(get("/admin/review/list").with(role(staff,7)).param("productId","11").param("playerId","1")
                    .param("rating","2").param("anonymous","false").param("keyword","100%")
                    .param("startTime","2026-11-20T12:00:00").param("endTime","2026-11-20T13:00:00"))
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.records[0].userId").doesNotExist())
                    .andExpect(jsonPath("$.data.records[0].orderId").doesNotExist())
                    .andExpect(jsonPath("$.data.records[0].userNickname").value("运营展示名"))
                    .andExpect(jsonPath("$.data.records[0].images").value(paths));
            String updated = """
                    {"productId":12,"playerId":3,"userId":7,"rating":5,"content":"客服编辑","anonymous":true}
                    """;
            mvc.perform(put("/admin/review/" + id).with(role(staff,7)).contentType("application/json").content(updated))
                    .andExpect(jsonPath("$.code").value(200));
            assertThat(jdbc.queryForObject("SELECT images FROM review WHERE id=?", String.class, id)).isNull();
            assertRatings("player",1,1,4);
            assertRatings("product",11,1,4);
            assertRatings("player",3,1,5);
            assertRatings("product",12,1,5);
            mvc.perform(post("/admin/review/batch-delete").with(role(staff,7)).contentType("application/json")
                            .content("{\"ids\":[" + id + ",999999]}"))
                    .andExpect(jsonPath("$.code").value(404));
            assertRatings("player",3,1,5);
            if ("CS".equals(staff)) {
                mvc.perform(post("/admin/review/batch-delete").with(role(staff,7)).contentType("application/json")
                                .content("{\"ids\":[" + id + "," + id + "]}"))
                        .andExpect(jsonPath("$.code").value(200));
            } else {
                mvc.perform(delete("/admin/review/" + id).with(role(staff,7))).andExpect(jsonPath("$.code").value(200));
            }
            assertRatings("player",3,0,0);
            assertRatings("product",12,0,0);
            assertThat(jdbc.queryForList("SELECT operation FROM operation_log WHERE module='review' AND target_id=? "
                    + "AND operator_type=? AND operator_id=7 ORDER BY id", String.class, id, staff))
                    .containsExactly("新增评价","编辑评价","删除评价");
        }
    }

    @Test void orderReviewCannotBeReboundAndAnonymizingRevokesOnlyItsLegacyReceipt() throws Exception {
        jdbc.update("INSERT INTO operation_log(module,operation,operator_type,operator_id,target_type,target_id,created_at) "
                + "SELECT 'review-privacy','PUBLISH_AUTHOR','USER',user_id,'review',id,created_at FROM review WHERE id IN(9,10)");
        String update = "{\"productId\":11,\"playerId\":1,\"userId\":7,\"rating\":4,\"content\":\"评价\",\"anonymous\":true}";
        mvc.perform(put("/admin/review/9").with(role("CS",7)).contentType("application/json").content(update.replace("userId\":7","userId\":8")))
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(put("/admin/review/9").with(role("CS",7)).contentType("application/json").content(update))
                .andExpect(jsonPath("$.code").value(200));
        assertThat(jdbc.queryForObject("SELECT order_id FROM review WHERE id=9", Long.class)).isEqualTo(99L);
        assertThat(jdbc.queryForList("SELECT operation FROM operation_log WHERE module='review-privacy' ORDER BY target_id",
                String.class)).containsExactly("REVOKED_AUTHOR","PUBLISH_AUTHOR");
    }

    private void assertRatings(String table, long id, int count, double average) {
        assertThat(jdbc.queryForObject("SELECT review_count FROM " + table + " WHERE id=?", Integer.class,id)).isEqualTo(count);
        assertThat(jdbc.queryForObject("SELECT avg_rating FROM " + table + " WHERE id=?", Double.class,id)).isEqualTo(average);
    }

    @Test void onlyOwnerOfConfirmedOrderCanReviewAndRatingIsValidated() throws Exception {
        Order order=new Order();order.setId(100L);order.setUserId(7L);order.setPlayerId(1L);order.setProductId(11L);order.setStatus("CONFIRMED");
        when(orders.getOne(any())).thenReturn(order);
        String body="{\"orderId\":100,\"rating\":5,\"content\":\"配合很好\",\"playerId\":999,\"id\":777}";
        mvc.perform(post("/order/review").with(role("USER",8)).contentType("application/json").content(body))
                .andExpect(jsonPath("$.code").value(404)).andExpect(jsonPath("$.msg").value("订单不存在"));
        order.setStatus("IN_PROGRESS");
        mvc.perform(post("/order/review").with(role("USER",7)).contentType("application/json").content(body)).andExpect(jsonPath("$.msg").value("订单状态不允许评价"));
        order.setStatus("CONFIRMED");
        mvc.perform(post("/order/review").with(role("USER",7)).contentType("application/json").content(body.replace("\"rating\":5","\"rating\":6"))).andExpect(jsonPath("$.code").value(400));
        mvc.perform(post("/order/review").with(role("USER",7)).contentType("application/json").content(body)).andExpect(jsonPath("$.code").value(200));
        assertThat(jdbc.queryForObject("SELECT player_id FROM review WHERE order_id=100",Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM review WHERE id=777",Integer.class)).isZero();
        mvc.perform(post("/order/review").with(role("USER",7)).contentType("application/json").content(body)).andExpect(jsonPath("$.msg").value("已评价，不可重复"));
    }

    @Test void reviewableOrdersRequireUserAuthentication() throws Exception {
        mvc.perform(get("/app/players/1/reviewable-orders")).andExpect(jsonPath("$.code").value(401));
        mvc.perform(get("/app/players/1/reviewable-orders").with(role("CS",1))).andExpect(jsonPath("$.code").value(403));
        when(orders.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(List.of());
        mvc.perform(get("/app/players/1/reviewable-orders").with(role("USER",7))).andExpect(jsonPath("$.code").value(200));
    }
    @Test void configurableCategoriesRequireAdminAndDisabledCategoriesAreHidden() throws Exception {
        mvc.perform(post("/admin/player-level").with(role("CS",1)).contentType("application/json").content("{\"name\":\"魔王护\",\"sortOrder\":5,\"status\":1}")).andExpect(jsonPath("$.code").value(403));
        mvc.perform(put("/admin/player-level/2").with(role("ADMIN",1)).contentType("application/json").content("{\"name\":\"魔王护\",\"sortOrder\":5,\"status\":1}")).andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/app/players/categories")).andExpect(jsonPath("$.data[0].name").value("魔王护"));
        mvc.perform(put("/admin/player-level/2").with(role("ADMIN",1)).contentType("application/json").content("{\"name\":\"魔王护\",\"sortOrder\":5,\"status\":0}")).andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/app/players/1")).andExpect(jsonPath("$.code").value(404));
        mvc.perform(delete("/admin/player-level/2").with(role("ADMIN",1))).andExpect(jsonPath("$.code").value(400));
    }

    @Test void playerSubmitsOwnHomepageWithoutPublishingUnreviewedMedia() throws Exception {
        String body="{\"nickname\":\"主页新昵称\",\"level\":1,\"id\":3,\"albumImages\":[\"/file/a.jpg\"],\"story\":\"我的故事\",\"coverImage\":\"/file/cover.jpg\",\"voiceUrl\":\"/file/voice.mp3\",\"voiceDuration\":12}";
        mvc.perform(put("/player/homepage").with(role("USER",1)).contentType("application/json").content(body)).andExpect(jsonPath("$.code").value(403));
        mvc.perform(put("/player/homepage").with(role("PLAYER",1)).contentType("application/json").content(body)).andExpect(jsonPath("$.code").value(200));
        assertThat(jdbc.queryForObject("SELECT level FROM player WHERE id=1",Integer.class)).isEqualTo(2);
        mvc.perform(get("/app/players/1")).andExpect(jsonPath("$.data.story").isEmpty()).andExpect(jsonPath("$.data.albumImages").isEmpty());
        org.mockito.Mockito.verify(governance).submit(org.mockito.ArgumentMatchers.eq(1L),org.mockito.ArgumentMatchers.any());
        mvc.perform(put("/player/homepage").with(role("PLAYER",1)).contentType("application/json").content("{\"voiceDuration\":61}")).andExpect(jsonPath("$.code").value(400));
        mvc.perform(put("/player/homepage").with(role("PLAYER",1)).contentType("application/json").content("{\"coverImage\":\"javascript:bad\"}")).andExpect(jsonPath("$.code").value(400));
        mvc.perform(put("/admin/player/1").with(role("ADMIN",1)).contentType("application/json").content("{\"level\":9999}")).andExpect(jsonPath("$.code").value(400));
        mvc.perform(put("/admin/player/1").with(role("ADMIN",1)).contentType("application/json").content("{\"level\":1}")).andExpect(jsonPath("$.code").value(200));
    }

    @Test void approvingApplicationAssignsOnlyAnEnabledLevelAndCannotRepeat() throws Exception {
        jdbc.update("INSERT INTO player(id,nickname,level,status) VALUES(4,'待审打手',1,'PENDING'),(5,'待审打手二',1,'PENDING')");
        jdbc.update("UPDATE player SET reject_reason='补充材料前的旧原因' WHERE id IN (4,5)");
        mvc.perform(put("/admin/player/4/approve").param("levelId","3").with(role("ADMIN",1)))
                .andExpect(jsonPath("$.code").value(409));
        assertThat(jdbc.queryForObject("SELECT status FROM player WHERE id=4",String.class)).isEqualTo("PENDING");
        mvc.perform(put("/admin/player/4/approve").param("levelId","2").with(role("ADMIN",1)))
                .andExpect(jsonPath("$.code").value(200));
        assertThat(jdbc.queryForObject("SELECT level FROM player WHERE id=4",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT status FROM player WHERE id=4",String.class)).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT reject_reason FROM player WHERE id=4",String.class)).isEmpty();
        mvc.perform(put("/admin/player/4/approve").param("levelId","1").with(role("ADMIN",1)))
                .andExpect(jsonPath("$.code").value(409));
        mvc.perform(put("/admin/player/5/approve").with(role("ADMIN",1)))
                .andExpect(jsonPath("$.code").value(200));
        assertThat(jdbc.queryForObject("SELECT level FROM player WHERE id=5",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT reject_reason FROM player WHERE id=5",String.class)).isEmpty();
    }

    @Test void batchApprovalClearsRejectionWithoutViolatingProductionNonNullConstraint() throws Exception {
        jdbc.update("INSERT INTO player(id,nickname,level,status,reject_reason) VALUES(4,'待审甲',1,'PENDING','旧原因'),(5,'待审乙',2,'PENDING','旧原因')");
        mvc.perform(post("/admin/player/batch/approve").with(role("ADMIN",1))
                        .contentType("application/json").content("{\"ids\":[4,5]}"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.success").value(2))
                .andExpect(jsonPath("$.data.failed").value(0));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM player WHERE id IN (4,5) AND status='ACTIVE' AND reject_reason=''",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT level FROM player WHERE id=5",Integer.class)).isEqualTo(2);
    }

    @Test void levelCaptchaExemptionSurvivesUnrelatedSaveAndExplicitValueWins() throws Exception {
        jdbc.update("UPDATE player_level SET grab_captcha_required=0 WHERE id=1");
        String base="{\"name\":\"高级打手\",\"sortOrder\":20,\"status\":1,\"priceIncreaseRate\":0,\"withdrawDepositAmount\":0";
        mvc.perform(put("/admin/player-level/1").with(role("ADMIN",1)).contentType("application/json")
                        .content(base+"}"))
                .andExpect(jsonPath("$.code").value(200));
        assertThat(jdbc.queryForObject("SELECT grab_captcha_required FROM player_level WHERE id=1",Integer.class)).isZero();
        mvc.perform(put("/admin/player-level/1").with(role("ADMIN",1)).contentType("application/json")
                        .content(base+",\"grabCaptchaRequired\":1}"))
                .andExpect(jsonPath("$.code").value(200));
        assertThat(jdbc.queryForObject("SELECT grab_captcha_required FROM player_level WHERE id=1",Integer.class)).isEqualTo(1);
        mvc.perform(put("/admin/player-level/1").with(role("ADMIN",1)).contentType("application/json")
                        .content(base+",\"grabCaptchaRequired\":0}"))
                .andExpect(jsonPath("$.code").value(200));
        assertThat(jdbc.queryForObject("SELECT grab_captcha_required FROM player_level WHERE id=1",Integer.class)).isZero();
    }

    @Test void onlyAdminCanConfigurePriceAndPlayerCannotOverrideIt() throws Exception {
        String level="{\"name\":\"金牌打手\",\"sortOrder\":10,\"status\":1,\"priceIncreaseRate\":10}";
        mvc.perform(put("/admin/player-level/2").with(role("CS",1)).contentType("application/json").content(level))
                .andExpect(jsonPath("$.code").value(403));
        mvc.perform(put("/admin/player-level/2").with(role("ADMIN",1)).contentType("application/json").content(level))
                .andExpect(jsonPath("$.data.priceIncreaseRate").value(10));
        mvc.perform(put("/admin/player-level/2").with(role("ADMIN",1)).contentType("application/json").content(level.replace(":10}",":101}")))
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(get("/app/players/1")).andExpect(jsonPath("$.data.priceIncreaseRate").value(10));
        mvc.perform(put("/admin/player/1").with(role("ADMIN",1)).contentType("application/json").content("{\"priceIncreaseRate\":15}"))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(put("/player/homepage").with(role("PLAYER",1)).contentType("application/json").content("{\"priceIncreaseRate\":0}"))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/app/players/1")).andExpect(jsonPath("$.data.priceIncreaseRate").value(15));
        mvc.perform(put("/admin/player/1").with(role("ADMIN",1)).contentType("application/json").content("{\"priceIncreaseRate\":-0.5}"))
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(put("/admin/player/1").with(role("ADMIN",1)).contentType("application/json").content("{\"priceIncreaseRate\":-1}"))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/app/players/1")).andExpect(jsonPath("$.data.priceIncreaseRate").value(10));
    }

    @Test void adminCanDeletePlayerOnlyAfterWorkAndFundsAreClear() throws Exception {
        jdbc.execute("CREATE TABLE IF NOT EXISTS order_player(order_id BIGINT,player_id BIGINT,role VARCHAR(20),status VARCHAR(20))");
        jdbc.execute("CREATE TABLE IF NOT EXISTS withdraw(id BIGINT AUTO_INCREMENT PRIMARY KEY,player_id BIGINT,status VARCHAR(20))");
        jdbc.execute("CREATE TABLE IF NOT EXISTS complaint(id BIGINT AUTO_INCREMENT PRIMARY KEY,player_id BIGINT,status VARCHAR(20))");
        jdbc.execute("CREATE TABLE IF NOT EXISTS player_reward(id BIGINT AUTO_INCREMENT PRIMARY KEY,player_id BIGINT,user_id BIGINT,status VARCHAR(20))");

        mvc.perform(delete("/admin/player/1").with(role("CS",1)))
                .andExpect(jsonPath("$.code").value(403));
        var wallet = new com.delta.player.entity.PlayerWallet();
        wallet.setBalance(new java.math.BigDecimal("1"));
        when(wallets.getByPlayerId(1L)).thenReturn(wallet);
        mvc.perform(delete("/admin/player/1").with(role("ADMIN",1)))
                .andExpect(jsonPath("$.code").value(409));
        wallet.setBalance(java.math.BigDecimal.ZERO);
        wallet.setPendingIncome(new java.math.BigDecimal("1"));
        mvc.perform(delete("/admin/player/1").with(role("ADMIN",1)))
                .andExpect(jsonPath("$.code").value(409));
        when(wallets.getByPlayerId(1L)).thenReturn(null);

        jdbc.update("INSERT INTO `order`(id,order_no,user_id,player_id,product_id,product_name,status) VALUES(101,'ORDER101',7,1,11,'进行中','ACCEPTED')");
        mvc.perform(delete("/admin/player/1").with(role("ADMIN",1)))
                .andExpect(jsonPath("$.code").value(409));
        jdbc.update("UPDATE `order` SET status='CONFIRMED' WHERE id=101");

        jdbc.update("INSERT INTO withdraw(player_id,status) VALUES(1,'PENDING')");
        mvc.perform(delete("/admin/player/1").with(role("ADMIN",1)))
                .andExpect(jsonPath("$.code").value(409));
        jdbc.update("UPDATE withdraw SET status='COMPLETED' WHERE player_id=1");

        jdbc.update("INSERT INTO complaint(player_id,status) VALUES(1,'PENDING')");
        mvc.perform(delete("/admin/player/1").with(role("ADMIN",1)))
                .andExpect(jsonPath("$.code").value(409));
        jdbc.update("UPDATE complaint SET status='RESOLVED' WHERE player_id=1");

        jdbc.update("INSERT INTO player_reward(player_id,user_id,status) VALUES(1,NULL,'REVERSAL_PENDING')");
        mvc.perform(delete("/admin/player/1").with(role("ADMIN",1)))
                .andExpect(jsonPath("$.code").value(409));
        jdbc.update("UPDATE player_reward SET status='COMPLETED' WHERE player_id=1");

        mvc.perform(delete("/admin/player/1").with(role("ADMIN",1)))
                .andExpect(jsonPath("$.code").value(200));
        assertThat(jdbc.queryForObject("SELECT deleted FROM player WHERE id=1", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT phone FROM player WHERE id=1", String.class)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT openid FROM player WHERE id=1", String.class)).isEqualTo("closed:1");
        assertThat(jdbc.queryForObject("SELECT nickname FROM player WHERE id=1", String.class)).isEqualTo("已注销打手");
    }

    @Test void directChatUsesAuthenticatedUserAndActiveTargetWithoutAnOrder() throws Exception {
        ChatSession session=new ChatSession();session.setId(123L);
        when(sessions.findOrCreate(1000000007L,2000000001L)).thenReturn(session);
        mvc.perform(post("/app/players/1/chat")).andExpect(jsonPath("$.code").value(401));
        mvc.perform(post("/app/players/1/chat").with(role("USER",7))).andExpect(jsonPath("$.data.id").value(123)).andExpect(jsonPath("$.data.targetName").value("测试打手"));
        mvc.perform(post("/app/players/2/chat").with(role("USER",7))).andExpect(jsonPath("$.code").value(404));
        mvc.perform(post("/app/players/1/chat").with(role("CS",7))).andExpect(jsonPath("$.code").value(403));
    }

    @Test void directoryAndProfileAgreeOnBookableCapacity() throws Exception {
        jdbc.update("UPDATE player SET is_online=1 WHERE id=1");
        checkBookable(true);
        jdbc.update("INSERT INTO `order`(id,order_no,user_id,player_id,product_id,product_name,status) VALUES(151,'sample-active',7,1,11,'测试服务','WAITING_TEAMMATE')");
        checkBookable(true);
        jdbc.update("INSERT INTO `order`(id,order_no,user_id,player_id,product_id,product_name,status) VALUES(152,'sample-team',7,3,11,'测试服务','IN_PROGRESS'),(153,'sample-third',7,1,11,'测试服务','ASSIGNED')");
        checkBookable(true);
        jdbc.update("INSERT INTO order_player(order_id,player_id,role,status) VALUES(152,1,'TEAMMATE','REJECTED'),(152,1,'TEAMMATE','ACCEPTED')");
        checkBookable(false);
        jdbc.update("UPDATE `order` SET status='COMPLETED' WHERE id=151");
        checkBookable(true);
        jdbc.update("UPDATE player SET is_online=0 WHERE id=1");
        checkBookable(false);
    }
    private void checkBookable(boolean expected) throws Exception {
        mvc.perform(get("/app/players").param("level","2")).andExpect(jsonPath("$.data.records[0].id").value(1))
                .andExpect(jsonPath("$.data.records[0].canOrder").value(expected));
        mvc.perform(get("/app/players/1")).andExpect(jsonPath("$.data.canOrder").value(expected));
    }
    @Test void offDutyPlayerRemainsVisibleWithOfflineState()throws Exception{
        jdbc.update("UPDATE player SET is_online=0 WHERE id=1");
        mvc.perform(get("/app/players").param("level","2")).andExpect(jsonPath("$.data.records[0].id").value(1))
                .andExpect(jsonPath("$.data.records[0].isOnline").value(0));
        mvc.perform(get("/app/players/1")).andExpect(jsonPath("$.data.canOrder").value(false));
    }
    @Test void audioUploadChecksRoleFormatAndSize() throws Exception {
        byte[] mp3=new byte[]{73,68,51,0,0,0,0,0};
        when(files.upload(any())).thenReturn("/file/test.mp3");
        var file=new org.springframework.mock.web.MockMultipartFile("file","voice.mp3","audio/mpeg",mp3);
        mvc.perform(multipart("/common/file/profile-audio").file(file).with(role("USER",7))).andExpect(jsonPath("$.code").value(403));
        mvc.perform(multipart("/common/file/profile-audio").file(file).with(role("PLAYER",1))).andExpect(jsonPath("$.data").value("/file/test.mp3"));
        mvc.perform(multipart("/common/file/profile-audio").file(new org.springframework.mock.web.MockMultipartFile("file","bad.mp3","audio/mpeg","bad".getBytes())).with(role("ADMIN",1))).andExpect(jsonPath("$.code").value(400));
    }

    @Test void publicRoutesCannotPerformWritesOrReusePlayerAuthorization() throws Exception {
        mvc.perform(delete("/product/11")).andExpect(jsonPath("$.code").value(401));
        mvc.perform(delete("/product/11").with(role("USER",7))).andExpect(jsonPath("$.code").value(403));
        mvc.perform(delete("/product/11").with(role("CS",1))).andExpect(jsonPath("$.code").value(403));
        mvc.perform(post("/maintenance/set").param("enabled","true")).andExpect(jsonPath("$.code").value(401));
        mvc.perform(post("/maintenance/set").param("enabled","true").with(role("USER",7)))
                .andExpect(jsonPath("$.code").value(403));
        mvc.perform(get("/player/profile").with(role("USER",7))).andExpect(jsonPath("$.code").value(403));
        mvc.perform(get("/file/wxpay/test.pem")).andExpect(jsonPath("$.code").value(401));
        mvc.perform(multipart("/common/file/upload").file(new org.springframework.mock.web.MockMultipartFile("file","x.png","image/png",new byte[]{1})))
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test void disabledPlayerDirectoryBlocksListingProfileChatAndReviewsOnBackend() throws Exception {
        when(configs.getConfigValue("player.directory.enabled", "true")).thenReturn("false");
        mvc.perform(get("/app/players")).andExpect(jsonPath("$.code").value(403));
        mvc.perform(get("/app/players/levels")).andExpect(jsonPath("$.code").value(403));
        mvc.perform(get("/app/players/categories")).andExpect(jsonPath("$.code").value(403));
        mvc.perform(get("/app/players/1")).andExpect(jsonPath("$.code").value(403));
        mvc.perform(get("/app/players/1/reviews")).andExpect(jsonPath("$.code").value(403));
        mvc.perform(get("/app/players/1/reviewable-orders").with(role("USER",7))).andExpect(jsonPath("$.code").value(403));
        mvc.perform(post("/app/players/1/chat").with(role("USER",7))).andExpect(jsonPath("$.code").value(403));
    }

}
