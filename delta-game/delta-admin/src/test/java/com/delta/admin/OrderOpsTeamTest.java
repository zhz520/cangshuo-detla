package com.delta.admin;

import com.delta.common.security.service.StaffPermissions;
import com.delta.pay.refund.OrderRefundWorkflowService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import com.delta.player.service.OrderTeamService;
import com.delta.common.exception.BusinessException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@SpringBootTest(classes=OrderOpsTeamTest.Fixture.class, properties={
        "spring.profiles.active=test",
        "spring.datasource.url=jdbc:h2:mem:ops-team;MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER,LEVEL,TRANSACTION",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.type=com.zaxxer.hikari.HikariDataSource",
        "spring.main.allow-bean-definition-overriding=true","logging.level.root=OFF"
})
@AutoConfigureMockMvc(print=org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE)
class OrderOpsTeamTest {
    @org.springframework.context.annotation.Configuration
    @org.springframework.context.annotation.Import({OrderAssignmentCandidatesTest.Config.class,
            com.delta.cs.controller.CsRelayController.class, com.delta.cs.controller.CsReplaceController.class,
            com.delta.cs.service.CsRelayReviewService.class, com.delta.cs.service.CsReplacementReviewService.class,
            com.delta.order.service.impl.OrderRelayRequestServiceImpl.class,
            com.delta.order.service.impl.PlayerReplaceRequestServiceImpl.class})
    static class Fixture {}
    // Optional disposable MySQL on a locally owned Windows named pipe. No network URL or external DB accepted.
    private static final String PIPE=System.getenv("ORDER_OPS_TEAM_TEST_PIPE");
    private static final boolean SHARED="1".equals(System.getenv("OPS520_MYSQL"));
    private static boolean mysql() { return SHARED || PIPE!=null; }
    @DynamicPropertySource static void fixture(DynamicPropertyRegistry props) {
        if (SHARED) {
            String port=System.getenv("TEST_MYSQL_PORT");
            String pass=System.getenv("TEST_MYSQL_PASSWORD");
            if (port==null || !port.matches("[1-9][0-9]{0,4}") || Integer.parseInt(port)>65535 || pass==null || pass.isEmpty())
                throw new IllegalStateException("Missing local MySQL fixture configuration");
            props.add("spring.datasource.url",()->"jdbc:mysql://127.0.0.1:"+port+"/ops520_team_qa?sslMode=DISABLED&allowPublicKeyRetrieval=true");
            props.add("spring.datasource.driver-class-name",()->"com.mysql.cj.jdbc.Driver");
            props.add("spring.datasource.username",()->"root");
            props.add("spring.datasource.password",()->pass);
            return;
        }
        if (PIPE==null) return;
        if (!PIPE.matches("OrderOpsTeam_[0-9a-f]{32}")) throw new IllegalArgumentException("Invalid local fixture");
        props.add("spring.datasource.url",()->"jdbc:mysql://localhost/order_ops_team_test?sslMode=DISABLED&socketFactory=com.mysql.cj.protocol.NamedPipeSocketFactory&PATH=%5C%5C.%5Cpipe%5C"+PIPE);
        props.add("spring.datasource.driver-class-name",()->"com.mysql.cj.jdbc.Driver");
        props.add("spring.datasource.username",()->"root");
    }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    @Autowired com.delta.common.mapper.ScheduledTaskMapper scheduledTasks;
    @Autowired OrderTeamService teams;
    @Autowired com.delta.common.mapper.OrderCapacityMapper capacity;
    @MockBean(name = "staffPermissions") StaffPermissions staffPermissions;
    @MockBean OrderRefundWorkflowService refunds;
    @MockBean com.delta.product.service.ProductService products;
    @MockBean com.delta.common.security.service.TokenService tokens;
    @MockBean com.delta.common.security.service.VerificationService verification;
    // Assignment uses real order eligibility; SKU quoting/stock is covered in ProductSkuIntegrationTest.
    @MockBean com.delta.product.service.ProductSkuService skus;
    @MockBean com.delta.common.order.SkuStock skuStock;
    @MockBean com.delta.common.security.service.RateLimitService rateLimits;
    @MockBean com.delta.common.redis.service.RedisService redis;
    @MockBean org.springframework.data.redis.core.StringRedisTemplate strings;
    @MockBean com.delta.common.chat.service.ChatSessionService chats;
    @Autowired com.delta.order.service.OrderService orders;


    static final OrderTeamService.Actor STAFF=new OrderTeamService.Actor("CS",81L);
    static final String TEAM="/cs/order/200/teammates";
    @BeforeEach void setup() {
        if (!mysql()) new ResourceDatabasePopulator(new ClassPathResource("reward-schema.sql")).execute(jdbc.getDataSource());
        else {
            assertThat(jdbc.queryForObject("SELECT DATABASE()",String.class)).isEqualTo(SHARED ? "ops520_team_qa" : "order_ops_team_test");
            if (SHARED) initializeEmptySharedQa();
            else assertThat(jdbc.queryForObject("SELECT marker FROM ops_team_test_guard",Integer.class)).isEqualTo(1);
            jdbc.update("DELETE FROM order_player WHERE order_id IN (200,8200,8201,8202)");
            jdbc.update("DELETE FROM order_progress WHERE order_id IN (200,8200,8201,8202)");
            jdbc.update("DELETE FROM refund_request WHERE order_id=200");
            jdbc.update("DELETE FROM player_income_settlement WHERE order_id=200");
            jdbc.update("DELETE FROM order_relay_request WHERE order_id=200");
            jdbc.update("DELETE FROM player_replace_request WHERE order_id=200");
            jdbc.update("DELETE FROM `order` WHERE id IN (200,8200,8201,8202)");
            jdbc.update("DELETE FROM player WHERE id BETWEEN 2 AND 6");
            jdbc.update("INSERT INTO `order`(id,order_no,user_id,product_id,product_name,amount,game_account,status) VALUES(200,'ops-order',1,1,'测试',100,'','PAID')");
            jdbc.update("INSERT INTO player(id,openid,nickname,status,level,is_online) VALUES(2,UUID(),'主打手','ACTIVE',2,1)");
        }
        when(staffPermissions.allowed("order.manage")).thenReturn(true);
        jdbc.update("DELETE FROM sys_config WHERE config_key='order.max_active_per_player'");
        jdbc.update("UPDATE `order` SET status='WAITING_TEAMMATE',player_id=2,cs_id=81,requested_player_level_id=2,required_player_count=2 WHERE id=200");
        for (int id=3;id<=6;id++) jdbc.update("INSERT INTO player(id,openid,nickname,status,level,is_online) VALUES(?,"+(mysql()?"UUID()":"RANDOM_UUID()")+",?,'ACTIVE',2,1)",id,"队员"+id);
    }
    private void initializeEmptySharedQa() {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()",Integer.class)!=0) return;
        java.nio.file.Path dir=java.nio.file.Path.of("").toAbsolutePath();
        while(dir!=null && !java.nio.file.Files.isDirectory(dir.resolve("deploy/migration/mysql"))) dir=dir.getParent();
        if(dir==null) throw new IllegalStateException("Canonical fixture schema not found");
        var setup=new ResourceDatabasePopulator();
        setup.setSqlScriptEncoding("UTF-8");
        for(String file:List.of("V001__baseline.sql","V002__additions.sql","V003__defaults.sql","V004__obsolete_keys.sql","V005__ops_team.sql"))
            setup.addScript(new org.springframework.core.io.FileSystemResource(dir.resolve("deploy/migration/mysql").resolve(file)));
        setup.execute(jdbc.getDataSource());
    }
    private long member(long player) {
        return jdbc.queryForObject("SELECT MAX(id) FROM order_player WHERE order_id=200 AND player_id=?",Long.class,player);
    }
    private String state(long member) {
        return jdbc.queryForObject("SELECT status FROM order_player WHERE id=?",String.class,member);
    }
    private OrderTeamService.Invite invite(long player, Long outgoing) {
        return new OrderTeamService.Invite(player,outgoing,null,"FIFTY_FIFTY",null,"调整");
    }
    @Test void rejectedExpiredRevokedAndReplacedPlayersCanReturnWithoutLosingRows() throws Exception {
        teams.invite(200L,STAFF,invite(3,null)); long rejected=member(3);
        teams.reject(200L,3L,rejected);
        teams.invite(200L,STAFF,invite(3,null)); long expired=member(3);
        jdbc.update("UPDATE order_player SET invite_deadline=TIMESTAMP '2001-01-01 00:00:00' WHERE id=?",expired);
        assertThat(teams.candidates(200L,STAFF,1,20,"队员3").players().getTotal()).isEqualTo(1);
        teams.invite(200L,STAFF,invite(3,null)); long revoked=member(3);
        teams.revoke(200L,STAFF,revoked,null);
        teams.invite(200L,STAFF,invite(3,null)); long accepted=member(3);
        org.assertj.core.api.Assertions.assertThatThrownBy(()->teams.accept(200L,3L,rejected)).isInstanceOf(BusinessException.class);
        teams.accept(200L,3L,accepted);
        teams.directMember(200L,STAFF,invite(4,3L)); long fourth=member(4);
        teams.directMember(200L,STAFF,invite(3,4L));
        assertThat(List.of(state(rejected),state(expired),state(revoked),state(accepted),state(fourth),state(member(3))))
                .containsExactly("REJECTED","EXPIRED","CANCELLED","REPLACED","REPLACED","ACCEPTED");
        teams.remove(200L,STAFF,member(3),"退队");
        teams.directMember(200L,STAFF,invite(3,null));
        assertThat(jdbc.queryForObject("SELECT status FROM `order` WHERE id=200",String.class)).isEqualTo("ACCEPTED");
    }
    @Test void changingPrimaryVoidsTheOutgoingPlayersInvitationButAllowsANewOne() {
        teams.invite(200L, new OrderTeamService.Actor("PLAYER", 2L), invite(3, null));
        long oldInvite = member(3);
        teams.primary(200L, STAFF, new OrderTeamService.Primary(4L, 2L, "交接"));
        assertThat(state(oldInvite)).isEqualTo("CANCELLED");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> teams.accept(200L, 3L, oldInvite))
                .isInstanceOf(BusinessException.class);
        teams.invite(200L, new OrderTeamService.Actor("PLAYER", 4L), invite(3, null));
        teams.accept(200L, 3L, member(3));
        assertThat(state(member(3))).isEqualTo("ACCEPTED");
    }

    @Test void staffChecksScopePermissionSharesCapacityLevelAndPrimaryVersion() throws Exception {
        String add="""
                {"inviteePlayerId":3,"splitType":"FIFTY_FIFTY"}
                """;
        when(staffPermissions.allowed("order.manage")).thenReturn(false);
        send(TEAM+"/direct",81,add,403);
        when(staffPermissions.allowed("order.manage")).thenReturn(true);
        send(TEAM+"/direct",82,add,403);
        send(TEAM+"/direct",81,"{\"inviteePlayerId\":3,\"splitType\":\"CUSTOM\",\"customAmount\":999999}",409);
        jdbc.update("UPDATE player SET level=1 WHERE id=3");
        send(TEAM+"/direct",81,add,403);
        jdbc.update("UPDATE player SET level=2 WHERE id=3");
        send(TEAM+"/direct",81,add,200);
        send(TEAM+"/direct",81,add,409);
        send(TEAM+"/direct",81,add.replace("3","4"),409);
        String primary="{\"playerId\":4,\"expectedPrimaryId\":2,\"reason\":\"调整\"}";
        send(TEAM+"/primary",82,primary,403);
        send(TEAM+"/primary",81,primary,200);
        send(TEAM+"/primary",81,primary,409);
        assertThat(jdbc.queryForObject("SELECT player_id FROM `order` WHERE id=200",Long.class)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_progress WHERE order_id=200 AND operator_type='CS' AND operator_id=81 AND type='PRIMARY_CHANGED'",Long.class)).isEqualTo(1);
        jdbc.update("UPDATE `order` SET status='COMPLETED' WHERE id=200");
        send(TEAM+"/primary",81,"{\"playerId\":5,\"expectedPrimaryId\":4,\"reason\":\"调整\"}",409);
    }

    @Test void csCanManagePublicPoolOrderAndPrimarySwapClearsDesignatedPlayer() throws Exception {
        jdbc.update("UPDATE `order` SET cs_id=NULL,designated_player_id=2 WHERE id=200");
        when(staffPermissions.allowed("order.manage")).thenReturn(true);
        send(TEAM + "/primary", 81, "{\"playerId\":4,\"expectedPrimaryId\":2,\"reason\":\"原指定打手离线\"}", 200);
        assertThat(jdbc.queryForObject("SELECT player_id FROM `order` WHERE id=200", Long.class)).isEqualTo(4L);
        assertThat(jdbc.queryForObject("SELECT designated_player_id FROM `order` WHERE id=200", Long.class)).isNull();
    }

    @Test void publicPoolTeamWriterRechecksCsAfterConcurrentAdminTransfer() throws Exception {
        jdbc.update("UPDATE `order` SET cs_id=NULL WHERE id=200");
        var locked = new CountDownLatch(1);
        var commit = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var transfer = pool.submit(() -> new org.springframework.transaction.support.TransactionTemplate(transactionManager)
                    .executeWithoutResult(status -> {
                        jdbc.update("UPDATE `order` SET cs_id=82 WHERE id=200");
                        locked.countDown();
                        try { if (!commit.await(8, TimeUnit.SECONDS)) throw new AssertionError("Test did not release transfer"); }
                        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
                    }));
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
            var direct = pool.submit(() -> {
                try { teams.directMember(200L, STAFF, invite(3, null)); return 200; }
                catch (BusinessException e) { return e.getCode(); }
            });
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> direct.get(300, TimeUnit.MILLISECONDS))
                    .isInstanceOf(java.util.concurrent.TimeoutException.class);
            commit.countDown();
            transfer.get(8, TimeUnit.SECONDS);
            assertThat(direct.get(8, TimeUnit.SECONDS)).isEqualTo(403);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_player WHERE order_id=200 AND player_id=3",
                    Integer.class)).isZero();
            teams.directMember(200L, new OrderTeamService.Actor("CS", 82L), invite(3, null));
            assertThat(state(member(3))).isEqualTo("ACCEPTED");
        } finally {
            commit.countDown();
            pool.shutdownNow();
        }
    }

    @Test void holdAndPostedIncomeBlockTeamWritesWithoutChangingParticipants() throws Exception {
        // Same lifecycle contract in both H2 and the canonical MySQL schema.
        if (mysql()) {
            long payment = 60200L;
            jdbc.update("INSERT INTO payment(id,payment_no,biz_type,order_id,user_id,pay_method,amount,status)"
                    + " VALUES(?,'ops-payment','ORDER',200,1,'BALANCE',100,'PAID') ON DUPLICATE KEY UPDATE id=id", payment);
            jdbc.update("INSERT INTO refund_request(id,refund_no,order_id,order_no,user_id,payment_id,payment_method,"
                    + "amount,reason,requester_type,requester_id,status,order_status_before)"
                    + " VALUES(60200,'ops-refund',200,'ops-order',1,?,'BALANCE',100,'测试','USER',1,'FAILED','WAITING_TEAMMATE')", payment);
        } else {
            jdbc.update("INSERT INTO refund_request(id,order_id,status) VALUES(60200,200,'FAILED')");
        }
        send(TEAM + "/direct", 81, "{\"inviteePlayerId\":3,\"splitType\":\"FIFTY_FIFTY\"}", 409);
        send(TEAM + "/primary", 81, "{\"playerId\":4,\"expectedPrimaryId\":2,\"reason\":\"退款核查\"}", 409);
        jdbc.update("DELETE FROM refund_request WHERE id=60200");
        teams.directMember(200L, STAFF, invite(3, null));
        assertThat(state(member(3))).isEqualTo("ACCEPTED");
        jdbc.update("INSERT INTO player_income_settlement(order_id,player_id,amount,status,release_at,next_attempt_at)"
                + " VALUES(200,2,1,'PENDING',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        send(TEAM + "/primary", 81, "{\"playerId\":4,\"expectedPrimaryId\":2,\"reason\":\"已经入账\"}", 409);
        assertThat(jdbc.queryForObject("SELECT player_id FROM `order` WHERE id=200", Long.class)).isEqualTo(2L);
    }

    private void liveDesignatedOrder() {
        jdbc.update("UPDATE `order` SET status='IN_PROGRESS',start_time=CURRENT_TIMESTAMP,designated_player_id=2 WHERE id=200");
        jdbc.update("INSERT INTO order_player(order_id,player_id,role,status) VALUES(200,2,'PRIMARY','ACCEPTED')");
    }

    @Test void relayChangesDesignationAfterScopeAndShareChecksThenNewPrimaryCanAccept() throws Exception {
        liveDesignatedOrder();
        jdbc.update("INSERT INTO order_player(order_id,player_id,role,status,invited_by,invited_by_type,split_type)"
                + " VALUES (200,3,'TEAMMATE','ACCEPTED',2,'PLAYER','THIRTY_SEVENTY'),"
                + " (200,5,'TEAMMATE','INVITED',2,'PLAYER','THIRTY_SEVENTY')");
        jdbc.update("INSERT INTO order_relay_request(id,order_id,original_player_id,split_type,split_amount)"
                + " VALUES(601,200,2,'CUSTOM',80)");
        mvc.perform(get("/cs/relay/list").param("taskId", "601").with(role("CS",81)))
                .andExpect(jsonPath("$.data.records[0].approvalAvailable").value(true));
        mvc.perform(get("/cs/relay/list").param("taskId", "601").with(role("CS",82)))
                .andExpect(jsonPath("$.data.records").isEmpty());
        send("/cs/relay/601/approve", 82, "{\"newPlayerId\":4}", 403);
        send("/cs/relay/601/approve", 81, "{\"newPlayerId\":4}", 409);
        assertThat(state(member(5))).isEqualTo("INVITED");
        assertThat(orders.getById(200L).getDesignatedPlayerId()).isEqualTo(2L);
        jdbc.update("UPDATE order_relay_request SET split_amount=10 WHERE id=601");
        send("/cs/relay/601/approve", 81, "{\"newPlayerId\":4}", 200);
        send("/cs/relay/601/approve", 81, "{\"newPlayerId\":4}", 409);
        mvc.perform(get("/cs/relay/list").param("taskId", "601").with(role("CS",81)))
                .andExpect(jsonPath("$.data.records[0].approvalAvailable").value(false));
        assertThat(orders.getById(200L).getDesignatedPlayerId()).isNull();
        assertThat(state(member(5))).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT role FROM order_player WHERE id=?", String.class, member(2))).isEqualTo("RELAY_OUT");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> orders.acceptOrder(200L, 2L)).isInstanceOf(BusinessException.class);
        orders.acceptOrder(200L, 4L);
        assertThat(orders.getById(200L).getStatus()).isEqualTo("ACCEPTED");
        orders.startOrder(200L, 4L);
        assertThat(orders.getById(200L).getStatus()).isEqualTo("IN_PROGRESS");
    }

    @Test void replacementAndOptionalAssignmentAreAtomicAndApplyAdminScope() throws Exception {
        liveDesignatedOrder();
        jdbc.update("INSERT INTO player_replace_request(id,order_id,user_id,old_player_id) VALUES(602,200,1,2)");
        jdbc.update("UPDATE player SET level=1 WHERE id=4");
        var path = "/cs/replace/602/approve";
        mvc.perform(put(path).with(role("CS",82)).contentType("application/json").content("{\"newPlayerId\":3}"))
                .andExpect(jsonPath("$.code").value(403));
        mvc.perform(put(path).with(role("CS",81)).contentType("application/json").content("{\"newPlayerId\":4}"))
                .andExpect(jsonPath("$.code").value(403));
        assertThat(orders.getById(200L).getStatus()).isEqualTo("IN_PROGRESS");
        assertThat(state(member(2))).isEqualTo("ACCEPTED");
        assertThat(orders.getById(200L).getDesignatedPlayerId()).isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT status FROM player_replace_request WHERE id=602",String.class)).isEqualTo("PENDING");
        mvc.perform(put(path).with(role("ADMIN",9)).contentType("application/json").content("{\"newPlayerId\":3}"))
                .andExpect(jsonPath("$.code").value(200));
        assertThat(orders.getById(200L).getStatus()).isEqualTo("ASSIGNED");
        assertThat(orders.getById(200L).getPlayerId()).isEqualTo(3L);
        assertThat(orders.getById(200L).getDesignatedPlayerId()).isNull();
        assertThat(state(member(2))).isEqualTo("REPLACED");
        assertThat(jdbc.queryForObject("SELECT operator_type FROM order_progress WHERE order_id=200 AND to_status='PAID'",
                String.class)).isEqualTo("ADMIN");
        orders.rejectAssign(200L, 3L, "临时无法履约");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> orders.acceptOrder(200L, 2L)).isInstanceOf(BusinessException.class);
        orders.acceptOrder(200L, 5L);
        assertThat(orders.getById(200L).getPlayerId()).isEqualTo(5L);
    }
    @Test void teamTimeoutReleasesCurrentSlotsWithoutVoidingHandoffIncome() {
        jdbc.update("DELETE FROM order_player WHERE order_id=200");
        jdbc.update("INSERT INTO order_player(order_id,player_id,role,status) VALUES " +
                "(200,1,'PRIMARY','ACCEPTED'),(200,2,'TEAMMATE','INVITED'),(200,3,'RELAY_OUT','ACCEPTED')");
        assertThat(scheduledTasks.releaseOrderPlayers(200L)).isEqualTo(2);
        assertThat(scheduledTasks.releaseOrderPlayers(200L)).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM order_player WHERE order_id=200 AND role='RELAY_OUT'",
                String.class)).isEqualTo("ACCEPTED");
    }

    @Test void directoryAndAutomaticAssignmentCountMixedRolesOnlyOnce() {
        jdbc.update("UPDATE player SET is_online=0 WHERE id<>3");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM player_level WHERE id=2",Integer.class)==0)
            jdbc.update("INSERT INTO player_level(id,name,status) VALUES(2,'测试等级',1)");
        jdbc.update("UPDATE player_level SET status=1,deleted=0 WHERE id=2");
        jdbc.update("INSERT INTO `order`(id,order_no,user_id,product_id,product_name,amount,status,player_id,cs_id,game_account) VALUES(8200,'slot-a',1,1,'测试',100,'ASSIGNED',3,81,''),(8201,'slot-b',1,1,'测试',100,'PAID',NULL,81,''),(8202,'slot-c',1,1,'测试',100,'PAID',NULL,81,'')");
        teams.directMember(200L,STAFF,invite(3,null));
        jdbc.update("INSERT INTO order_player(order_id,player_id,role,status) VALUES(8200,3,'PRIMARY','ACCEPTED')");
        // Relay-out retains an income share, not a capacity reservation on another active order.
        jdbc.update("UPDATE `order` SET status='IN_PROGRESS',player_id=4 WHERE id=8201");
        jdbc.update("INSERT INTO order_player(order_id,player_id,role,status) VALUES(8201,3,'RELAY_OUT','ACCEPTED')");
        assertThat(capacity.full(List.of(3L),3)).isEmpty();
        assertThat(capacity.autoCandidate(8202L,3,2)).isEqualTo(3L);
        jdbc.update("DELETE FROM order_player WHERE order_id=8201 AND role='RELAY_OUT'");
        jdbc.update("UPDATE `order` SET status='PAID',player_id=NULL WHERE id=8201");
        teams.primary(8201L,STAFF,new OrderTeamService.Primary(3L,null,null));
        assertThat(capacity.full(List.of(3L),3)).containsExactly(3L);
        assertThat(capacity.autoCandidate(8202L,3,2)).isNull();
        teams.remove(200L,STAFF,member(3),"退出协同");
        assertThat(capacity.full(List.of(3L),3)).isEmpty();
        assertThat(capacity.autoCandidate(8202L,3,2)).isEqualTo(3L);
    }

    @Test void doubleClickCannotCreateTwoActiveRowsAndCustomLimitIsHonored() throws Exception {
        var gate=new CountDownLatch(1);
        var pool=Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Callable<Boolean> add=()->{
                gate.await(5,TimeUnit.SECONDS);
                try {teams.directMember(200L,STAFF,invite(3,null));return true;}
                catch(BusinessException expected) {assertThat(expected.getMessage()).contains("已满");return false;}
            };
            var first=pool.submit(add); var second=pool.submit(add);gate.countDown();
            assertThat(List.of(first.get(10,TimeUnit.SECONDS),second.get(10,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true,false);
        } finally {pool.shutdownNow();}
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_player WHERE order_id=200 AND player_id=3",Integer.class)).isEqualTo(1);
        jdbc.update("INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group) VALUES('order.max_active_per_player','接单上限','1','number','订单配置')");
        var result=teams.candidates(200L,STAFF,1,20,"队员4");
        assertThat(result.maxConcurrent()).isEqualTo(1);
        jdbc.update("INSERT INTO `order`(id,order_no,user_id,product_id,product_name,amount,status,game_account,cs_id) VALUES(8200,'limit-check',1,1,'测试',100,'PAID','',81)");
        org.assertj.core.api.Assertions.assertThatThrownBy(()->teams.primary(8200L,STAFF,new OrderTeamService.Primary(3L,null,null)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("上限");
    }

    @Test void concurrentPrimaryAndTeammateWritesShareTheThirdAndFinalSlot() throws Exception {
        for(int i=0;i<3;i++) jdbc.update("INSERT INTO `order`(id,order_no,user_id,product_id,product_name,amount,status,player_id,cs_id,game_account) VALUES(?,?,1,1,'测试',100,?,?,81,'')",
                8200+i,"ops-"+i,i==2?"PAID":"IN_PROGRESS",i==2?null:3);
        assertThat(teams.candidates(200L,STAFF,1,20,"队员3").maxConcurrent()).isEqualTo(3);
        var gate=new CountDownLatch(1);
        var pool=Executors.newFixedThreadPool(2);
        try {
            var direct=pool.submit(()->attempt(gate,()->teams.directMember(200L,STAFF,invite(3,null))));
            var primary=pool.submit(()->attempt(gate,()->teams.primary(8202L,STAFF,new OrderTeamService.Primary(3L,null,null))));
            gate.countDown();
            assertThat(List.of(direct.get(10,TimeUnit.SECONDS),primary.get(10,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true,false);
        } finally {pool.shutdownNow();}
        assertThat(teams.candidates(200L,STAFF,1,20,"队员3").players().getRecords())
                .allMatch(row->row.activeOrders()==3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM `order` o WHERE o.player_id=3 OR EXISTS(SELECT 1 FROM order_player m WHERE m.order_id=o.id AND m.player_id=3 AND m.status='ACCEPTED')",Long.class)).isEqualTo(3);
    }
    private boolean attempt(CountDownLatch gate,Runnable fn) throws Exception {
        gate.await(5,TimeUnit.SECONDS);
        try {fn.run();return true;} catch(BusinessException e){assertThat(e.getMessage()).contains("上限");return false;}
    }
    private void send(String path,long cs,String body,int code) throws Exception {
        mvc.perform(post(path).with(role("CS",cs)).contentType("application/json").content(body)).andExpect(jsonPath("$.code").value(code));
    }
    private RequestPostProcessor role(String type, long id) {
        return authentication(new UsernamePasswordAuthenticationToken(Map.of("userId", id, "userType", type), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + type))));
    }
}
