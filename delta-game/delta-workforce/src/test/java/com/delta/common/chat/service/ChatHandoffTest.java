package com.delta.common.chat.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.delta.common.chat.controller.ChatHandoffController;
import com.delta.common.chat.domain.entity.ChatMessage;
import com.delta.common.security.service.StaffPermissions;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.access.AccessDeniedException;
import com.delta.common.chat.handler.ChatWebSocketHandler;
import com.delta.common.chat.mapper.ChatMessageMapper;
import com.delta.common.chat.mapper.ChatSessionMapper;
import com.delta.common.customer.CsRoutingService;
import com.delta.common.tenant.TenantContext;
import com.delta.common.websocket.manager.WebSocketSessionManager;
import com.delta.common.security.service.TokenService;
import com.delta.common.security.service.RateLimitService;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.transaction.support.TransactionTemplate;
import static org.mockito.Mockito.*;
import com.delta.common.exception.BusinessException;
import com.delta.workforce.service.CsRoutingAdminService;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.event.TransactionalEventListener;

import javax.sql.DataSource;
import java.time.LocalTime;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ChatHandoffTest {
    @Configuration @EnableTransactionManagement(proxyTargetClass=true) @EnableMethodSecurity
    static class Tx {
        @Bean DataSourceTransactionManager transactions(DataSource source) { return new DataSourceTransactionManager(source); }
    }
    static class Deliveries {
        final List<ChatHandoffService.Transferred> committed = new CopyOnWriteArrayList<>();
        @TransactionalEventListener public void receive(ChatHandoffService.Transferred e) { committed.add(e); }
    }

    AnnotationConfigApplicationContext ctx;
    JdbcTemplate jdbc, server;
    String db;
    WebSocketSessionManager sockets;
    TokenService auth;
    ChatHandoffService service;
    Deliveries events;

    @BeforeEach void prepare() throws Exception {
        db = "ops_chat_test_" + UUID.randomUUID().toString().replace("-","");
        String port = System.getenv("OPS_CHAT_TEST_MYSQL_PORT");
        DataSource ds;
        if (port == null) {
            ds = new DriverManagerDataSource("jdbc:h2:mem:"+db+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");
        } else {
            if (!port.matches("[0-9]{1,5}")) throw new IllegalArgumentException("isolated loopback port required");
            String base="jdbc:mysql://127.0.0.1:"+port+"/";
            String opts="?sslMode=DISABLED&allowPublicKeyRetrieval=true";
            String credential=System.getenv().getOrDefault("TEST_MYSQL_PASSWORD","");
            server=new JdbcTemplate(new DriverManagerDataSource(base+opts,"root",credential));
            server.execute("CREATE DATABASE "+db);
            ds=new DriverManagerDataSource(base+db+opts,"root",credential);
        }
        jdbc = new JdbcTemplate(ds);
        for (String ddl : List.of(
                "CREATE TABLE admin(id BIGINT PRIMARY KEY,nickname VARCHAR(20),username VARCHAR(20),role VARCHAR(12),status INT,deleted INT)",
                "CREATE TABLE staff_shift(admin_id BIGINT PRIMARY KEY,online INT)",
                "CREATE TABLE staff_shift_window(admin_id BIGINT PRIMARY KEY,start_time TIME,end_time TIME)",
                "CREATE TABLE staff_role(code VARCHAR(12) PRIMARY KEY,permissions VARCHAR(128),enabled INT)",
                "CREATE TABLE staff_role_member(admin_id BIGINT PRIMARY KEY,role_code VARCHAR(12))",
                "CREATE TABLE chat_session(id BIGINT AUTO_INCREMENT PRIMARY KEY,created_at TIMESTAMP NULL,updated_at TIMESTAMP NULL,rating INT,rating_comment VARCHAR(500),rated_at TIMESTAMP NULL,id1 BIGINT,id2 BIGINT,status VARCHAR(12),transfer_version BIGINT DEFAULT 0,last_message_at TIMESTAMP NULL,UNIQUE(id1,id2,status))",
                "CREATE TABLE `order`(id BIGINT PRIMARY KEY,user_id BIGINT,cs_id BIGINT)",
                "CREATE TABLE chat_session_order(session_id BIGINT,order_id BIGINT,PRIMARY KEY(session_id,order_id))",
                "CREATE TABLE chat_session_handoff(session_id BIGINT,transfer_version BIGINT,from_cs BIGINT,to_cs BIGINT,note VARCHAR(500),PRIMARY KEY(session_id,transfer_version))",
                "CREATE TABLE chat_message(id BIGINT AUTO_INCREMENT PRIMARY KEY,created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,sender_id BIGINT,session_id BIGINT,sender_type VARCHAR(20),type VARCHAR(20),content VARCHAR(500),is_read INT)",
                "CREATE TABLE operation_log(module VARCHAR(30),operation VARCHAR(30),operator_type VARCHAR(12),operator_id BIGINT,target_type VARCHAR(30),target_id BIGINT,detail VARCHAR(500))"
        )) jdbc.execute(ddl);
        jdbc.update("INSERT INTO admin VALUES (1,'A','A','CS',1,0),(2,'B','B','CS',1,0),(3,'C','C','CS',1,0),(4,'D','D','CS',1,0)");
        jdbc.update("INSERT INTO staff_shift VALUES (1,1),(2,1),(3,1),(4,0)");
        jdbc.update("INSERT INTO staff_role VALUES ('CS','[\"order.manage\",\"order.read\",\"chat.manage\"]',1),('CHAT','[\"chat.manage\"]',1)");
        jdbc.update("INSERT INTO chat_session(id,id1,id2,status) VALUES (11,1000000007,3000000001,'ACTIVE')");
        jdbc.update("INSERT INTO chat_message(session_id,sender_type,type,content,is_read) VALUES (11,'USER','TEXT','history',1)");
        jdbc.update("INSERT INTO `order` VALUES (101,7,1),(102,7,NULL),(103,7,1),(104,8,1)");
        jdbc.update("INSERT INTO chat_session_order VALUES (11,101),(11,102)");
        ctx = new AnnotationConfigApplicationContext();
        ctx.registerBean(DataSource.class,()->ds);
        ctx.registerBean(JdbcTemplate.class,()->jdbc);
        var cfg=new MybatisConfiguration();
        cfg.addMapper(ChatSessionMapper.class); cfg.addMapper(ChatMessageMapper.class);
        var factory=new MybatisSqlSessionFactoryBean();
        factory.setConfiguration(cfg); factory.setDataSource(ds);
        var template=new SqlSessionTemplate(Objects.requireNonNull(factory.getObject()));
        ctx.registerBean(ChatSessionMapper.class,()->template.getMapper(ChatSessionMapper.class));
        ctx.registerBean(ChatMessageMapper.class,()->template.getMapper(ChatMessageMapper.class));
        sockets=new WebSocketSessionManager(); auth=mock(TokenService.class);
        ctx.registerBean(WebSocketSessionManager.class,()->sockets);
        ctx.getBeanFactory().registerSingleton("testAuthentication",auth);
        ctx.getBeanFactory().registerSingleton("testRateLimit",mock(RateLimitService.class));
        ctx.registerBean("staffPermissions",StaffPermissions.class,()->new StaffPermissions(jdbc));
        ctx.register(Tx.class,ChatHandoffService.class,ChatHandoffController.class,Deliveries.class,ChatServiceImpl.class,ChatWebSocketHandler.class);
        ctx.refresh(); service=ctx.getBean(ChatHandoffService.class); events=ctx.getBean(Deliveries.class);
    }
    @AfterEach void clean() {
        SecurityContextHolder.clearContext();
        if (ctx!=null) ctx.close();
        if(server!=null) server.execute("DROP DATABASE "+db);
        else if(jdbc!=null) jdbc.execute("SHUTDOWN");
    }

    long count(String sql) { return jdbc.queryForObject(sql,Long.class); }
    void denied(int expected,Runnable action) {
        assertThat(assertThrows(BusinessException.class,action::run).getCode()).isEqualTo(expected);
    }
    void login(long id,String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Map.of("userId",id,"userType",role),null,List.of(new SimpleGrantedAuthority("ROLE_"+role))));
    }

    @Test void transferApiRequiresStaffGrantAndResourceOwnership() {
        var api=ctx.getBean(ChatHandoffController.class);
        login(1,"USER");
        assertThrows(AccessDeniedException.class,()->api.options(11));
        login(3,"CS"); denied(403,()->api.context(11));
        login(1,"CS");
        jdbc.update("INSERT INTO staff_role VALUES('NOCHAT','[\"order.manage\"]',1)");
        jdbc.update("INSERT INTO staff_role_member VALUES(1,'NOCHAT')");
        var body=new ChatHandoffController.TransferRequest(2L,0L,null);
        assertThrows(AccessDeniedException.class,()->api.transfer(11,body));
        jdbc.update("DELETE FROM staff_role_member");
        assertThat(api.transfer(11,body).getCode()).isEqualTo(200);
        denied(403,()->api.context(11));
        login(2,"CS"); assertThat(api.context(11).getCode()).isEqualTo(200);
    }

    @Test void ownerTransfersOnlyLinkedOrdersAndPrivateNoteAfterCommit() {
        assertThat(service.options(11,1L,"CS").online()).extracting(ChatHandoffService.Candidate::id).containsExactly(2L,3L);
        assertThat(service.transfer(11,1L,"CS",2L,0L,"交接")).isOne();
        assertThat(service.context(11,2L,"CS")).isEqualTo(new ChatHandoffService.Context(List.of(102L,101L),"交接"));
        var policy=new CsRoutingService(jdbc);
        for(long order:List.of(101L,102L)) {
            policy.assertCsCanHandleOrder(order,2L);
            denied(403,()->policy.assertCsCanHandleOrder(order,1L));
        }
        assertThat(count("SELECT COUNT(*) FROM `order` WHERE id IN (103,104) AND cs_id=1")).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM chat_message WHERE session_id=11 AND sender_type='USER'")).isOne();
        assertThat(count("SELECT COUNT(*) FROM chat_message WHERE sender_type='SYSTEM' AND content NOT LIKE '%交接%'")).isOne();
        assertThat(count("SELECT COUNT(*) FROM operation_log WHERE operator_type='CS' AND operator_id=1 AND target_id=11 AND detail NOT LIKE '%交接%'")).isOne();
        denied(403,()->service.context(11,1L,"CS"));
        assertThat(events.committed).containsExactly(new ChatHandoffService.Transferred(11,1,2));
    }

    @Test void denyNonOwnersInvalidTargetsAndStaleIncludingABA() {
        denied(403,()->service.transfer(11,1L,"PLAYER",2L,0L,null));
        denied(403,()->service.transfer(11,2L,"CS",3L,0L,null));
        denied(400,()->service.transfer(11,1L,"CS",1L,0L,null));
        denied(409,()->service.transfer(11,1L,"CS",4L,0L,null));
        jdbc.update("INSERT INTO staff_role_member VALUES(3,'CHAT')");
        denied(409,()->service.transfer(11,1L,"CS",3L,0L,null));
        assertThat(service.options(11,1L,"CS").online()).extracting(ChatHandoffService.Candidate::id).containsExactly(2L);
        service.transfer(11,9L,"ADMIN",2L,0L,null);
        service.transfer(11,2L,"CS",1L,1L,null);
        denied(409,()->service.transfer(11,1L,"CS",2L,0L,null));
        assertThat(count("SELECT COUNT(*) FROM operation_log WHERE operator_type='ADMIN' AND operator_id=9")).isOne();
        jdbc.update("UPDATE chat_session SET status='CLOSED' WHERE id=11");
        denied(409,()->service.transfer(11,1L,"CS",2L,2L,null));
        assertThat(events.committed).hasSize(2);
    }

    @Test void changedOrderOwnerOrCustomerAndDuplicateActivePairRollBackEverything() {
        jdbc.update("UPDATE `order` SET cs_id=3 WHERE id=102");
        denied(409,()->service.transfer(11,1L,"CS",2L,0L,null));
        jdbc.update("UPDATE `order` SET cs_id=NULL,user_id=8 WHERE id=102");
        denied(409,()->service.transfer(11,1L,"CS",2L,0L,null));
        jdbc.update("INSERT INTO chat_session(id,id1,id2,status) VALUES(12,1000000007,3000000002,'ACTIVE')");
        denied(409,()->service.transfer(11,1L,"CS",2L,0L,null));
        assertThat(count("SELECT transfer_version FROM chat_session WHERE id=11")).isZero();
        assertThat(count("SELECT cs_id FROM `order` WHERE id=101")).isOne();
        assertThat(count("SELECT COUNT(*) FROM chat_session_handoff")).isZero();
        assertThat(count("SELECT COUNT(*) FROM operation_log")).isZero();
        assertThat(count("SELECT COUNT(*) FROM chat_message WHERE sender_type='SYSTEM'")).isZero();
        assertThat(events.committed).isEmpty();
    }

    @Test void concurrentAdminsWithSameVersionHaveOneWinner() throws Exception {
        var pool=Executors.newFixedThreadPool(2);
        var start=new CyclicBarrier(2);
        try {
            List<Future<Integer>> outcomes=new ArrayList<>();
            for(long target:List.of(2L,3L)) outcomes.add(pool.submit(()->{
                start.await(5,TimeUnit.SECONDS);
                try { service.transfer(11,9L,"ADMIN",target,0L,null); return 200; }
                catch(BusinessException e) { return e.getCode(); }
            }));
            assertThat(List.of(outcomes.get(0).get(10,TimeUnit.SECONDS),outcomes.get(1).get(10,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200,409);
            assertThat(count("SELECT COUNT(*) FROM operation_log")).isOne();
            long target=events.committed.get(0).recipient();
            assertThat(count("SELECT COUNT(*) FROM `order` WHERE cs_id="+target)).isEqualTo(2);
            assertThat(events.committed).hasSize(1);
        } finally { pool.shutdownNow(); }
    }

    @Test void orderEntryAndCardsBindVerifiedCustomerOnlyAndOldStaffWritesAreRejected() {
        var chat=ctx.getBean(ChatServiceImpl.class);
        jdbc.update("DELETE FROM chat_session_order");
        assertThat(chat.findOrCreateForOrder(1000000007L,3000000001L,101).getId()).isEqualTo(11L);
        denied(403,()->chat.findOrCreateForOrder(1000000007L,3000000001L,104));
        var card=new ChatMessage(); card.setSessionId(11L); card.setSenderId(7L); card.setSenderType("USER");
        card.setType("ORDER"); card.setContent("{\"id\":\"104\"}");
        denied(403,()->chat.saveMessage(card));
        card.setContent("{\"id\":102}"); chat.saveMessage(card);
        assertThat(service.context(11,1L,"CS").orderIds()).containsExactly(102L,101L);
        service.transfer(11,1L,"CS",2L,0L,null);
        assertThat(chat.findOrResumeSupport(1000000007L,3000000001L).getId()).isEqualTo(11L);
        assertThat(chat.getById(11L).getId2()).isEqualTo(3000000002L);
        assertThat(chat.listMessages(11L,1,10).getRecords()).hasSize(3);
        var stale=new ChatMessage(); stale.setSessionId(11L); stale.setSenderId(1L); stale.setSenderType("CS");
        stale.setType("TEXT"); stale.setContent("reply");
        denied(403,()->chat.saveMessage(stale));
        denied(403,()->chat.markRead(11L,"CS:1"));
        assertThat(chat.markRead(11L,"CS:2")).isPositive();
    }

    @Test void socketHintIsForCurrentTenantOnlyAfterCommitNotRollback() throws Exception {
        var delivery=new ArrayList<String>();
        var other=new ArrayList<String>();
        for (String tenant:List.of("tenant-a","tenant-b")) {
            var ws=mock(WebSocketSession.class);
            String ephemeral=UUID.randomUUID().toString();
            when(auth.authenticate(ephemeral)).thenReturn(Map.of("userType","CS","userId",2L));
            when(ws.getAttributes()).thenReturn(Map.of("authenticatedToken",ephemeral));
            when(ws.isOpen()).thenReturn(true);
            doAnswer(call->{
                (tenant.equals("tenant-a")?delivery:other).add(((TextMessage)call.getArgument(0)).getPayload());
                return null;
            }).when(ws).sendMessage(any());
            sockets.add(WebSocketSessionManager.buildKey(tenant,"CS",2L),ws);
        }
        var tx=new TransactionTemplate(ctx.getBean(DataSourceTransactionManager.class));
        try (var ignored=TenantContext.open("tenant-a")) {
            tx.executeWithoutResult(st->{ service.transfer(11,1L,"CS",2L,0L,"private"); st.setRollbackOnly(); });
            assertThat(delivery).isEmpty();
            tx.executeWithoutResult(st->{ service.transfer(11,1L,"CS",2L,0L,"private"); assertThat(delivery).isEmpty(); });
        }
        assertThat(delivery).hasSize(1);
        var payload=com.alibaba.fastjson2.JSON.parseObject(delivery.get(0));
        assertThat(payload.keySet()).containsExactlyInAnyOrder("type","handoff","sessionId");
        assertThat(payload.getString("handoff")).isEqualTo("received");
        assertThat(payload.getLongValue("sessionId")).isEqualTo(11L);
        assertThat(other).isEmpty();
    }

    @Test void dailyWindowsPersistAcrossMidnightWithoutChangingManualOnline() {
        var shifts=new CsRoutingAdminService(jdbc,new CsRoutingService(jdbc));
        shifts.setShift(2,"20:00","03:00");
        shifts.setShift(3,"10:00","20:00");
        assertThat(shifts.shiftWindows()).hasSize(2);
        var night=service.options(11,1L,"CS").online().get(0);
        for(String s:List.of("20:00","23:59","00:00","02:59"))
            assertThat(ChatHandoffService.onShift(LocalTime.parse(s),night.start(),night.end())).isTrue();
        for(String s:List.of("03:00","19:59"))
            assertThat(ChatHandoffService.onShift(LocalTime.parse(s),night.start(),night.end())).isFalse();
        denied(400,()->shifts.setShift(2,"20:00","20:00"));
        denied(400,()->shifts.setShift(2,null,"03:00"));
        shifts.setShift(2,null,null);
        assertThat(shifts.shiftWindows()).hasSize(1);
        assertThat(count("SELECT online FROM staff_shift WHERE admin_id=2")).isOne();
    }
}
