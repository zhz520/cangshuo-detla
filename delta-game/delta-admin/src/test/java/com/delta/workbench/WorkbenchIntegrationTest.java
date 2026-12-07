package com.delta.workbench;

import com.delta.platform.PlatformRemote;
import com.delta.platform.PlatformService;
import com.delta.admin.MySqlTestSupport;
import com.delta.common.config.SecurityConfig;
import com.delta.common.security.filter.JwtAuthenticationFilter;
import com.delta.common.security.handler.AccessDeniedHandlerImpl;
import com.delta.common.security.handler.AuthenticationEntryPointImpl;
import com.delta.common.security.service.StaffPermissions;
import com.delta.common.security.service.TokenService;
import com.delta.message.service.impl.SystemNotificationServiceImpl;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = WorkbenchIntegrationTest.Config.class, properties = {
        "spring.profiles.active=test", "spring.datasource.type=com.zaxxer.hikari.HikariDataSource",
        "spring.sql.init.mode=never"
})
@AutoConfigureMockMvc
@Transactional
class WorkbenchIntegrationTest {
    @Configuration
    @EnableAutoConfiguration(excludeName = "com.alibaba.druid.spring.boot3.autoconfigure.DruidDataSourceAutoConfigure")
    @MapperScan("com.delta.message.mapper")
    @Import({WorkbenchController.class, WorkbenchService.class, WorkbenchScopes.class, SystemNotificationServiceImpl.class,
            SecurityConfig.class, JwtAuthenticationFilter.class, AuthenticationEntryPointImpl.class, AccessDeniedHandlerImpl.class})
    static class Config {}

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        boolean mysql = MySqlTestSupport.enabled("WORKBENCH_TEST_MYSQL");
        registry.add("spring.datasource.url", () -> mysql ? MySqlTestSupport.jdbcUrl("workbench_qa") : "jdbc:h2:mem:workbench;MODE=MySQL;DB_CLOSE_DELAY=-1");
        registry.add("spring.datasource.driver-class-name", () -> mysql ? "com.mysql.cj.jdbc.Driver" : "org.h2.Driver");
        registry.add("spring.datasource.username", () -> mysql ? MySqlTestSupport.username() : "sa");
        registry.add("spring.datasource.password", () -> mysql ? MySqlTestSupport.password() : "");
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired WorkbenchService service;
    @MockBean com.delta.common.membership.CustomerMembershipQuery memberships;
    @Autowired SystemNotificationServiceImpl notices;
    @Autowired MockMvc mvc;
    @MockBean TokenService tokens;
    @MockBean StaffPermissions permissions;
    @MockBean PlatformService platform;
    @MockBean PlatformRemote remote;
    @MockBean com.delta.system.service.SysConfigService config;
    @MockBean com.delta.pay.service.PaymentService payments;
    @MockBean com.delta.common.workbench.UserAccountTodoQuery userAccountTodoQuery;

    @BeforeEach void fixtures() {
        if (!"1".equals(System.getenv("WORKBENCH_TEST_MYSQL"))) {
            new ResourceDatabasePopulator(new ClassPathResource("workbench-fixtures.sql"),
                    new ClassPathResource("db/workbench.sql")).execute(jdbc.getDataSource());
        }
        when(permissions.forStaff(91L, "ADMIN")).thenReturn(List.of("*", "order.refund"));
        when(permissions.forStaff(10L, "CS")).thenReturn(List.of("order.manage", "order.read", "chat.manage"));
        when(permissions.forStaff(11L, "CS")).thenReturn(List.of("order.manage", "order.read"));
        when(permissions.forStaff(12L, "CS")).thenReturn(List.of("user.read"));
        when(platform.featureEnabled(eq("identity_verification"), anyString())).thenReturn(true);
        when(remote.project()).thenReturn(JsonNodeFactory.instance.objectNode().put("maintenanceUntil", "2099-01-01T00:00:00Z"));
    }

    @Test void readingDoesNotCompleteTaskOrAffectOtherStaffAndStateChangesReopenUnread() {
        order(1, 100, null, "PAID");
        var cs = scope("CS", 10);
        var other = scope("CS", 11);
        var item = service.tasks(cs, "ASSIGN", WorkbenchService.Filter.ALL, 1, 5).tasks().get(0);
        service.read(cs, List.of(ref(item)), true);
        service.read(cs, List.of(ref(item)), true);
        assertThat(service.summary(cs).pending()).isEqualTo(1);
        assertThat(service.summary(cs).unread()).isZero();
        assertThat(service.summary(other).unread()).isEqualTo(1);
        assertThat(service.tasks(cs, "ASSIGN", WorkbenchService.Filter.ALL, 1, 5).tasks().get(0).acknowledged()).isTrue();

        jdbc.update("UPDATE `order` SET updated_at=TIMESTAMPADD(MINUTE,-45,CURRENT_TIMESTAMP) WHERE id=1");
        service.read(cs, List.of(ref(item)), false);
        assertThat(service.summary(cs).unread()).isEqualTo(1);
        assertThat(service.summary(cs).urgent()).isEqualTo(1);
        service.readAll(cs);
        assertThat(service.summary(cs).unread()).isZero();
        jdbc.update("UPDATE `order` SET status='ASSIGNED',player_id=70,assign_time=CURRENT_TIMESTAMP WHERE id=1");
        assertThat(service.summary(cs).pending()).isZero();
        assertThat(service.summary(cs).handledToday()).isEqualTo(1);
    }

    @Test void identityReviewCountIsScopedAndRemainsPendingAfterReading() throws Exception {
        when(permissions.forStaff(92L, "ADMIN")).thenReturn(List.of("user.manage"));
        when(permissions.forStaff(93L, "ADMIN")).thenReturn(List.of("user.read"));
        when(permissions.forStaff(13L, "CS")).thenReturn(List.of("user.manage"));
        long id = 89100L;
        for (String status : List.of("PENDING", "PENDING", "DRAFT", "APPROVED", "REJECTED"))
            jdbc.update("INSERT INTO identity_verification(user_id,status,submitted_at) VALUES(?,?,CURRENT_TIMESTAMP)", ++id, status);
        var reviewer = scope("ADMIN", 92);
        mvc.perform(get("/workbench/summary").with(auth("ADMIN", 92)))
                .andExpect(jsonPath("$.data.pendingIdentityReviewCount").value(2));
        service.readAll(reviewer);
        assertThat(service.summary(reviewer).unread()).isZero();
        assertThat(service.summary(reviewer).pendingIdentityReviewCount()).isEqualTo(2);
        assertThat(service.summary(scope("ADMIN", 93)).pendingIdentityReviewCount()).isZero();
        assertThat(service.summary(scope("CS", 13)).pendingIdentityReviewCount()).isZero();
        when(platform.featureEnabled("identity_verification", "disabled.example")).thenReturn(false);
        assertThat(service.summary(service.scope("ADMIN", 92, "disabled.example")).pendingIdentityReviewCount()).isZero();

        jdbc.update("UPDATE identity_verification SET status='APPROVED' WHERE user_id=89101");
        assertThat(service.summary(reviewer).pendingIdentityReviewCount()).isEqualTo(1);
        jdbc.update("UPDATE identity_verification SET status='REJECTED' WHERE user_id=89102");
        assertThat(service.summary(reviewer).pendingIdentityReviewCount()).isZero();
    }

    @Test void relayAcceptanceIsOwnedDisjointAndNotAStaffReview() {
        order(13601, 100, 70L, "ASSIGNED");
        order(13602, 100, 70L, "ASSIGNED");
        jdbc.update("INSERT INTO order_relay_request(id,order_id,original_player_id,new_player_id,status,reviewed_at) VALUES(13601,13601,71,70,'APPROVED',CURRENT_TIMESTAMP)");
        var player = scope("PLAYER",70);
        assertThat(service.tasks(player,"RELAY_ACCEPT",WorkbenchService.Filter.ALL,1,10).tasks())
                .extracting(WorkbenchService.Task::id).containsExactly("13601");
        assertThat(service.tasks(player,"ACCEPT",WorkbenchService.Filter.ALL,1,10).tasks())
                .extracting(WorkbenchService.Task::id).containsExactly("13602");
        for(var viewer : List.of(scope("PLAYER",71),scope("USER",100),scope("CS",10)))
            assertThat(service.tasks(viewer,"RELAY_ACCEPT",WorkbenchService.Filter.ALL,1,10).tasks()).isEmpty();
        service.readAll(player);
        assertThat(service.summary(player).pending()).isEqualTo(2);
        assertThat(service.summary(player).unread()).isZero();
        jdbc.update("UPDATE `order` SET status='ACCEPTED',accept_time=CURRENT_TIMESTAMP WHERE id=13601");
        assertThat(service.summary(player).pending()).isOne();
    }

    @Test void ownOrdersOnlyAndGuestsCannotUseWorkbench() throws Exception {
        order(1, 100, null, "PENDING_PAYMENT");
        order(2, 101, null, "PENDING_PAYMENT");
        order(3, 100, null, "COMPLETED");
        var other = scope("USER", 101);
        var item = service.tasks(other, "PAY", WorkbenchService.Filter.ALL, 1, 5).tasks().get(0);
        service.read(scope("USER", 100), List.of(ref(item)), false);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workbench_receipt", Long.class)).isZero();
        assertThat(service.summary(scope("USER", 100)).pending()).isEqualTo(2);
        mvc.perform(get("/workbench/tasks").with(auth("GUEST", 100))).andExpect(status().isForbidden());
        mvc.perform(get("/workbench/tasks").with(auth("USER", 100)).param("kind", "PAY"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.tasks[0].id").value("1"))
                .andExpect(jsonPath("$.data.tasks.length()").value(1));
        mvc.perform(get("/workbench/summary").with(auth("CS", 12))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.categories.length()").value(0));
    }

    @Test void staffQueuesUseRealStatesRoleExplicitGrantAndOrderOwnership() {
        when(permissions.forStaff(13601L, "CS")).thenReturn(List.of("*", "order.refund"));
        when(permissions.forStaff(13602L, "CS")).thenReturn(List.of("*"));
        when(permissions.forStaff(13603L, "ADMIN")).thenReturn(List.of("demo.read", "*"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> scope("ADMIN", 13603))
                .isInstanceOf(com.delta.common.exception.BusinessException.class);
        for (int i = 1; i <= 3; i++) {
            int id = 13600 + i;
            order(id, 100, null, "IN_PROGRESS");
            if (i <= 2) jdbc.update("UPDATE `order` SET cs_id=? WHERE id=?", id, id);
            jdbc.update("INSERT INTO complaint(id,order_id,user_id,player_id,type,content,status,updated_at) VALUES(?,?,100,70,'OTHER','fixture','PENDING',CURRENT_TIMESTAMP)", id,id);
            jdbc.update("INSERT INTO refund_request(id,refund_no,order_id,order_no,user_id,amount,reason,order_status_before,requester_type,requester_id,status,submitted_at) VALUES(?,?,?,?,100,1,'fixture','IN_PROGRESS','USER',100,?,CURRENT_TIMESTAMP)", id,"WB-"+id,id,"QA-"+id,i==3 ? "CS_REVIEWED" : "REQUESTED");
            jdbc.update("INSERT INTO order_relay_request(id,order_id,original_player_id,status,updated_at) VALUES(?,?,70,'PENDING',CURRENT_TIMESTAMP)", id,id);
            jdbc.update("INSERT INTO player_replace_request(id,order_id,user_id,status,created_at) VALUES(?,?,100,'PENDING',CURRENT_TIMESTAMP)", id,id);
        }
        jdbc.update("INSERT INTO player(id,openid,status,created_at) VALUES(13601,'badge-fixture','PENDING',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO player_deposit_refund(id,refund_no,user_id,player_id,payment_id,amount,reason,status,created_at) VALUES(13601,'D1',100,13601,13601,1,'fixture','PENDING',CURRENT_TIMESTAMP),(13602,'D2',100,13601,13602,1,'fixture','REFUNDED',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO grab_risk_event(id,player_id,order_id,event_type,status,occurred_at) VALUES(13601,70,13601,'CAPTCHA_REJECTED','OPEN',CURRENT_TIMESTAMP),(13602,70,13602,'CAPTCHA_REJECTED','DISMISSED',CURRENT_TIMESTAMP)");
        var cs = scope("CS",13601);
        var counts = service.summary(cs).categories().stream().collect(java.util.stream.Collectors.toMap(
                WorkbenchSummary.WorkbenchCategory::kind, WorkbenchSummary.WorkbenchCategory::pending));
        assertThat(counts).containsEntry("COMPLAINT",2L).containsEntry("RELAY",2L).containsEntry("REPLACE",2L)
                .containsEntry("REFUND",1L).containsEntry("DEPOSIT_REFUND",1L).containsEntry("ENROLLMENT",1L)
                .doesNotContainKeys("IDENTITY","WITHDRAW","GRAB_RISK");
        assertThat(service.tasks(scope("CS",13602), "REFUND", WorkbenchService.Filter.ALL, 1, 5).tasks()).isEmpty();
        var admin = scope("ADMIN",91);
        service.readAll(admin);
        assertThat(service.summary(admin).categories()).filteredOn(c -> c.kind().equals("GRAB_RISK"))
                .singleElement().satisfies(c -> { assertThat(c.unread()).isZero(); assertThat(c.pending()).isOne(); });
        jdbc.update("UPDATE grab_risk_event SET status='DISMISSED',reviewed_at=CURRENT_TIMESTAMP WHERE id=13601");
        jdbc.update("UPDATE player_deposit_refund SET status='REJECTED',reviewed_at=CURRENT_TIMESTAMP WHERE id=13601");
        assertThat(service.tasks(admin, "GRAB_RISK", WorkbenchService.Filter.ALL, 1, 5).tasks()).isEmpty();
        assertThat(service.tasks(cs, "DEPOSIT_REFUND", WorkbenchService.Filter.ALL, 1, 5).tasks()).isEmpty();
    }

    @Test void staffChatMenuCountsDistinctOwnActiveUnreadSessionsNotMessages() {
        jdbc.update("INSERT INTO chat_session(id,id1,id2,status) VALUES(13610,1000000001,3000000010,'ACTIVE'),(13611,1000000002,3000000010,'CLOSED'),(13612,1000000003,3000000011,'ACTIVE')");
        long messageId = 13610L;
        for (long sid : List.of(13610L,13610L,13611L,13612L))
            jdbc.update("INSERT INTO chat_message(id,session_id,sender_type,is_read,content,created_at) VALUES(?,?,'USER',0,'fixture',CURRENT_TIMESTAMP)",
                    ++messageId, sid);
        var cs = scope("CS",10);
        assertThat(service.summary(cs).chatUnread()).isEqualTo(2);
        assertThat(service.summary(cs).chatUnreadSessions()).isOne();
        jdbc.update("UPDATE chat_message SET is_read=1 WHERE session_id=13610");
        assertThat(service.summary(cs).chatUnreadSessions()).isZero();
    }

    @Test void adminUnionSupportsVirtualTasksAndPaging() {
        when(remote.pendingReleaseVersion()).thenReturn("1.6.0");
        order(4, 103, null, "PAID");
        var admin = scope("ADMIN", 91);
        assertThat(service.summary(admin).pending()).isEqualTo(2);
        assertThat(service.tasks(admin, "", WorkbenchService.Filter.ALL, 1, 1).hasMore()).isTrue();
        assertThat(service.tasks(admin, "UPDATE", WorkbenchService.Filter.ALL, 1, 1).tasks().get(0).reference()).isEqualTo("1.6.0");
        service.readAll(admin);
        assertThat(service.summary(admin).unread()).isZero();
        assertThat(service.summary(admin).pending()).isEqualTo(2);
        assertThat(service.summary(scope("PLAYER", 70)).pending()).isZero();
    }

    @Test void broadcastReceiptsArePrivateAndDoNotModifyTheNotification() {
        notices.send("CS", 0L, "系统通知", "测试广播", "TEST", null);
        notices.send("CS", 10L, "专属通知", "测试收件人", "TEST", null);
        var broadcast = notices.inbox("CS", 11L, 1, 20, "").getRecords().get(0);
        assertThat(notices.unreadCount("CS", 10L)).isEqualTo(2);
        assertThat(notices.unreadCount("CS", 11L)).isEqualTo(1);
        assertThat(notices.markRead("CS", 11L, broadcast.getId())).isTrue();
        assertThat(notices.inbox("CS", 11L, 1, 20, "").getRecords().get(0).getIsRead()).isEqualTo(1);
        assertThat(notices.unreadCount("CS", 11L)).isZero();
        assertThat(notices.unreadCount("CS", 10L)).isEqualTo(2);
        notices.markAllRead("CS", 10L);
        notices.markAllRead("CS", 10L);
        assertThat(notices.unreadCount("CS", 10L)).isZero();
        assertThat(notices.unreadCount("CS", 12L)).isEqualTo(1);
        assertThat(notices.getById(broadcast.getId()).getIsRead()).isZero();
    }

    @Test void replyClearsChatTaskWhileReadOnlyClearsChatBadge() {
        jdbc.update("INSERT INTO chat_session(id,id1,id2,status) VALUES(1,1000000100,3000000010,'ACTIVE')");
        jdbc.update("INSERT INTO chat_message(id,session_id,sender_type,is_read,content,created_at) "
                + "VALUES(1,1,'USER',0,'qa',TIMESTAMPADD(MINUTE,-20,CURRENT_TIMESTAMP))");
        var cs = scope("CS", 10);
        assertThat(service.summary(cs).chatUnread()).isEqualTo(1);
        assertThat(service.tasks(cs, "CHAT", WorkbenchService.Filter.ALL, 1, 5).tasks()).hasSize(1);
        assertThat(service.summary(scope("CS", 11)).pending()).isZero();
        jdbc.update("UPDATE chat_message SET is_read=1 WHERE id=1");
        assertThat(service.summary(cs).chatUnread()).isZero();
        assertThat(service.summary(cs).pending()).isEqualTo(1);
        jdbc.update("INSERT INTO chat_message(id,session_id,sender_type,is_read,content,created_at) "
                + "VALUES(2,1,'CS',0,'qa reply',CURRENT_TIMESTAMP)");
        assertThat(service.summary(cs).pending()).isZero();
    }

    @Test void manualReviewIsPendingAndChangesPhaseWithoutLosingTheTask() {
        jdbc.update("INSERT INTO player_homepage_revision(id,player_id,payload,status,created_at) "
                + "VALUES('review-1',70,'{}','PENDING_SYSTEM',CURRENT_TIMESTAMP)");
        var admin = scope("ADMIN", 91);
        var item = service.tasks(admin, "MATERIAL", WorkbenchService.Filter.ALL, 1, 5).tasks().get(0);
        service.read(admin, List.of(ref(item)), false);
        assertThat(service.summary(admin).unread()).isZero();
        jdbc.update("UPDATE player_homepage_revision SET status='PENDING_REVIEW' WHERE id='review-1'");
        assertThat(service.summary(admin).unread()).isEqualTo(1);
        jdbc.update("UPDATE player_homepage_revision SET status='APPROVED',reviewed_at=CURRENT_TIMESTAMP WHERE id='review-1'");
        assertThat(service.summary(admin).pending()).isZero();
    }

    @Test void newTeammateSeesAnInvitationEvenWhenServiceHasStarted() {
        order(40, 100, 70L, "IN_PROGRESS");
        jdbc.update("INSERT INTO order_player(id,order_id,player_id,role,status,created_at,invite_deadline) "
                + "VALUES(81,40,71,'TEAMMATE','INVITED',CURRENT_TIMESTAMP,TIMESTAMPADD(MINUTE,5,CURRENT_TIMESTAMP))");
        var invitee = scope("PLAYER", 71);
        assertThat(service.tasks(invitee, "INVITE", WorkbenchService.Filter.ALL, 1, 5).tasks()).hasSize(1);
        assertThat(service.tasks(scope("PLAYER", 72), "INVITE", WorkbenchService.Filter.ALL, 1, 5).tasks()).isEmpty();
        jdbc.update("UPDATE \u0060order\u0060 SET status='COMPLETED' WHERE id=40");
        assertThat(service.tasks(invitee, "INVITE", WorkbenchService.Filter.ALL, 1, 5).tasks()).isEmpty();
    }

    @Test void depositTaskUsesExistingPaymentRulesAndDisappearsAfterTopUp() {
        jdbc.update("INSERT INTO `user`(id,openid) VALUES(44,'fixture')");
        jdbc.update("INSERT INTO player(id,openid,status) VALUES(70,'fixture','ACTIVE')");
        jdbc.update("INSERT INTO player_wallet(player_id,balance) VALUES(70,20.00)");
        when(config.getConfigValue(eq("player.deposit_mode"), anyString())).thenReturn("BEFORE_WITHDRAW");
        when(payments.playerDepositRequiredAmount(44L)).thenReturn(new java.math.BigDecimal("100.00"));
        when(payments.playerDepositPaidAmount(44L)).thenReturn(new java.math.BigDecimal("60.00"));
        var player = scope("PLAYER", 70);
        assertThat(service.tasks(player, "DEPOSIT", WorkbenchService.Filter.ALL, 1, 5).tasks())
                .singleElement().extracting(WorkbenchService.Task::reference).isEqualTo("需补缴 ¥40");
        when(payments.playerDepositPaidAmount(44L)).thenReturn(new java.math.BigDecimal("100.00"));
        assertThat(service.summary(scope("PLAYER", 70)).pending()).isZero();
    }

    @Test void customerAccountSetupTasksAppearInWorkbenchAndClearOnCompletion() throws Exception {
        when(userAccountTodoQuery.evaluate(100L))
                .thenReturn(new com.delta.common.workbench.UserAccountTodoQuery.Status(true, true));
        var user = scope("USER", 100);
        assertThat(service.summary(user).pending()).isEqualTo(2);
        assertThat(service.summary(user).unread()).isEqualTo(2);
        assertThat(service.tasks(user, "", WorkbenchService.Filter.ALL, 1, 10).tasks())
                .extracting(WorkbenchService.Task::kind, WorkbenchService.Task::id)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("SET_PASSWORD", "password"),
                        org.assertj.core.groups.Tuple.tuple("BIND_WECHAT_NOTICE", "wechat-notice"));

        service.readAll(user);
        assertThat(service.summary(user).unread()).isZero();
        assertThat(service.summary(user).pending()).isEqualTo(2);

        when(userAccountTodoQuery.evaluate(100L))
                .thenReturn(new com.delta.common.workbench.UserAccountTodoQuery.Status(false, true));
        mvc.perform(get("/workbench/tasks").with(auth("USER", 100)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tasks.length()").value(1))
                .andExpect(jsonPath("$.data.tasks[0].kind").value("BIND_WECHAT_NOTICE"));

        when(userAccountTodoQuery.evaluate(100L))
                .thenReturn(new com.delta.common.workbench.UserAccountTodoQuery.Status(false, false));
        assertThat(service.summary(scope("USER", 100)).pending()).isZero();
    }

    private WorkbenchService.Scope scope(String role, long id) { return service.scope(role, id, "test.example"); }
    private WorkbenchService.TaskRef ref(WorkbenchService.Task task) {
        return new WorkbenchService.TaskRef(task.kind(), task.id(), task.version());
    }
    private RequestPostProcessor auth(String type, long id) {
        return authentication(new UsernamePasswordAuthenticationToken(Map.of("userId", id, "userType", type),
                null, List.of(new SimpleGrantedAuthority("ROLE_" + type))));
    }
    private void order(long id, long user, Long player, String state) {
        jdbc.update("INSERT INTO `order`(id,order_no,user_id,player_id,product_id,product_name,amount,game_account,status,created_at,updated_at) "
                + "VALUES (?,?,?, ?,1,'测试服务',1.00,'test',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", id, "QA-" + id, user, player, state);
    }
}
