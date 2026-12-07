package com.delta.admin;

import com.delta.admin.controller.AdminOrderController;
import com.delta.admin.service.AdminOrderManagement;
import com.delta.admin.service.AdminOrderManagement.*;
import com.delta.common.exception.BusinessException;
import com.delta.common.order.SkuStock;
import com.delta.common.security.service.StaffPermissions;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantDefinition;
import com.delta.common.tenant.TenantProperties;
import com.delta.common.tenant.TenantRegistry;
import com.delta.common.tenant.TenantRequestFilter;
import com.delta.common.security.service.TokenService;
import com.delta.system.service.config.InstanceWebUrls;
import com.delta.order.entity.Order;
import com.delta.order.service.OrderService;
import com.delta.order.service.OrderViewService;
import com.delta.product.entity.Product;
import com.delta.product.service.ProductService;
import com.delta.product.service.ProductSkuService;
import com.delta.system.service.SysConfigService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/** Native mode: DML only, on a pre-migrated, disposable loopback V009 schema with a dedicated fixture principal. */
@SpringBootTest(classes=AdminOrderManagementTest.Config.class,properties={"spring.profiles.active=test",
        "spring.datasource.type=com.zaxxer.hikari.HikariDataSource","spring.main.allow-bean-definition-overriding=true",
        "mybatis-plus.global-config.db-config.logic-delete-field=deleted"})
@AutoConfigureMockMvc(print=org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE)
class AdminOrderManagementTest {
    private static final boolean MYSQL="1".equals(System.getenv("DELTA_ORDER_MYSQL"));
    private static String catalog() {
        String id=System.getenv("DELTA_ORDER_FIXTURE_ID");
        if(id==null || !id.matches("[a-f0-9]{32}")) throw new IllegalStateException("Expected isolated order fixture id");
        return "delta_order_"+id;
    }
    @DynamicPropertySource static void database(DynamicPropertyRegistry r) {
        String signingKey=UUID.randomUUID().toString()+UUID.randomUUID();
        r.add("jwt.secret",()->signingKey);
        if (!MYSQL) {
            r.add("spring.datasource.url",()->"jdbc:h2:mem:adminOrder;MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER,LEVEL,TRANSACTION");
            r.add("spring.datasource.driver-class-name",()->"org.h2.Driver");
            r.add("spring.datasource.username",()->"sa"); r.add("spring.datasource.password",()->"");
            return;
        }
        int port=Integer.parseInt(System.getenv("DELTA_ORDER_MYSQL_PORT"));
        if(port<1 || port>65535)throw new IllegalArgumentException("Invalid loopback port");
        r.add("spring.datasource.url",()->"jdbc:mysql://127.0.0.1:"+port+"/"+catalog()+"?sslMode=DISABLED&allowPublicKeyRetrieval=true");
        r.add("spring.datasource.driver-class-name",()->"com.mysql.cj.jdbc.Driver");
        r.add("spring.datasource.username",()->"delta_order_qa");
        r.add("spring.datasource.password",()->Objects.requireNonNull(System.getenv("DELTA_ORDER_MYSQL_PASSWORD")));
    }
    @Configuration @Import({RewardGrabIntegrationTest.Config.class, AdminOrderController.class,com.delta.cs.controller.CsOrderController.class,OrderViewService.class,SkuStock.class,TokenService.class,TenantRequestFilter.class})
    static class Config {}
    @Autowired JdbcTemplate jdbc;
    @Autowired AdminOrderManagement service;
    @Autowired OrderService orders;
    @Autowired MockMvc mvc;
    @Autowired PlatformTransactionManager transactions;
    @MockBean ProductService products;
    @MockBean ProductSkuService skus;
    @MockBean SysConfigService configs;
    @MockBean StringRedisTemplate strings;
    @MockBean(name="staffPermissions") StaffPermissions permissions;
    @MockBean com.delta.pay.refund.OrderRefundWorkflowService refunds;
    @Autowired TokenService tokens;
    @MockBean TenantRegistry registry;
    @MockBean TenantProperties tenantMode;
    @MockBean com.delta.common.security.service.VerificationService verify;
    @MockBean com.delta.common.security.service.RateLimitService rates;
    @MockBean com.delta.common.redis.service.RedisService redis;
    @MockBean com.delta.common.chat.service.ChatSessionService chats;
    @MockBean com.delta.order.service.PlayerReplaceRequestService replacements;
    @MockBean com.delta.common.customer.CsRoutingService routing;

    long admin,user;
    private String key(){return UUID.randomUUID().toString().replace("-","");}
    @BeforeEach void setup() throws Exception {
        if (!MYSQL) {
            var pop=new ResourceDatabasePopulator(new ClassPathResource("reward-schema.sql"),new ClassPathResource("admin-order-books.sql"));
            pop.setSqlScriptEncoding("UTF-8");pop.execute(Objects.requireNonNull(jdbc.getDataSource()));
        } else {
            try(var conn=jdbc.getDataSource().getConnection()) {assertThat(conn.getCatalog()).isEqualTo(catalog());}
            assertThat(jdbc.queryForObject("SELECT SUBSTRING_INDEX(CURRENT_USER(),'@',1)",String.class)).isEqualTo("delta_order_qa");
            jdbc.queryForList("SELECT order_source,deleted FROM `order` WHERE 1=0");
        }
        String name=key();
        jdbc.update("INSERT INTO admin(username,password,role) VALUES(?,'test-only','ADMIN')",name);
        admin=jdbc.queryForObject("SELECT id FROM admin WHERE username=?",Long.class,name);
        jdbc.update("INSERT INTO `user`(openid,nickname,status) VALUES(?,'qa',1)",name);
        user=jdbc.queryForObject("SELECT id FROM `user` WHERE openid=?",Long.class,name);
        when(permissions.forStaff(admin,"ADMIN")).thenReturn(List.of("order.manage"));
        when(permissions.allowed("order.manage")).thenReturn(true);
        when(configs.getConfigValue(anyString(),anyString())).thenAnswer(i->i.getArgument(1));
        when(strings.opsForValue()).thenReturn(mock(ValueOperations.class));
        var product=new Product();product.setId(11L);product.setName("Fixture");product.setStatus(1);product.setPrice(new BigDecimal("30"));
        when(products.getById(11L)).thenReturn(product);
        when(registry.isSharedEnabled()).thenReturn(true);
        when(tenantMode.isEnabled()).thenReturn(true);
        var topology=new TenantProperties();
        topology.setEnabled(true);
        var first=new TenantProperties.Tenant();
        first.setHosts(List.of("routed.test","localhost"));
        var other=new TenantProperties.Tenant();
        other.setHosts(List.of("other.test"));
        topology.setTenants(Map.of("order-qa",first,"other-qa",other));
        var registrations=new TenantRegistry(topology);
        TenantDefinition site=registrations.findById("order-qa").orElseThrow();
        when(registry.findByHost("other.test")).thenReturn(registrations.findByHost("other.test"));
        when(registry.findById("order-qa")).thenReturn(Optional.of(site));
        when(registry.findByHost("localhost")).thenReturn(Optional.of(site));
        when(registry.findByHost("routed.test")).thenReturn(Optional.of(site));
        TenantContext.open("order-qa");
        login("ADMIN");
    }
    private UsernamePasswordAuthenticationToken token(String type){
        return new UsernamePasswordAuthenticationToken(Map.of("userId",admin,"userType",type,"tenantId","order-qa"),null,List.of(new SimpleGrantedAuthority("ROLE_"+type)));
    }
    private void login(String type){SecurityContextHolder.getContext().setAuthentication(token(type));}
    @AfterEach void reset(){SecurityContextHolder.clearContext();TenantContext.clear();}
    private long draft(){return service.create(new Manual(user,11L,null,"","","")).getId();}
    private void action(Action a, Long target, Long... ids){service.batch(new Batch(a,List.of(ids),target));}
    private void remove(long... ids){action(Action.DELETE,null,Arrays.stream(ids).boxed().toArray(Long[]::new));}
    private long count(String sql,long id){return jdbc.queryForObject(sql,Long.class,id);}
    private long logs(long id){return count("SELECT COUNT(*) FROM operation_log WHERE target_type='order' AND target_id=?",id);}
    private void reject(long id){assertThatThrownBy(()->remove(id)).isInstanceOf(BusinessException.class);assertThat(orders.getById(id).getArchived()).isZero();}
    private long pay(long id,String status) {
        String no=key();
        jdbc.update("INSERT INTO payment(payment_no,order_id,user_id,biz_type,amount,pay_method,status,paid_at) VALUES(?,?,?,'ORDER',30,'BALANCE',?,CURRENT_TIMESTAMP)",no,id,user,status);
        long payment=jdbc.queryForObject("SELECT id FROM payment WHERE payment_no=?",Long.class,no);
        if (!"PAYING".equals(status)) {
            jdbc.update("INSERT INTO `transaction`(type,user_type,user_id,amount,balance_before,balance_after,related_order_id,related_payment_id) VALUES('CONSUMPTION','USER',?,-30,30,0,?,?)",user,id,payment);
            if ("REFUNDED".equals(status))
                jdbc.update("INSERT INTO `transaction`(type,user_type,user_id,amount,balance_before,balance_after,related_order_id,related_payment_id) VALUES('REFUND','USER',?,30,0,30,?,?)",user,id,payment);
        }
        return payment;
    }
    private void settlement(long id,String status) {
        jdbc.update("UPDATE `order` SET status='CONFIRMED',settled=1,settle_amount=24,settle_time=CURRENT_TIMESTAMP WHERE id=?",id);
        jdbc.update("INSERT INTO order_settlement_ledger(order_id,amount,player_amount,club_amount,cs_amount) VALUES(?,30,24,6,0)",id);
        jdbc.update("INSERT INTO player_income_settlement(order_id,player_id,amount,status,release_at,next_attempt_at) VALUES(?,1,24,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",id,status);
    }
    @Test void manualUsesRealPriceNoPaymentInlineEditAndSkuReleaseOnce(){
        long id=draft();Order o=orders.getById(id);
        assertThat(o.getOrderSource()).isEqualTo("MANUAL");assertThat(o.getStatus()).isEqualTo("PENDING_PAYMENT");
        assertThat(o.getAmount()).isEqualByComparingTo("30"); assertThat(count("SELECT COUNT(*) FROM payment WHERE order_id=?",id)).isZero();
        assertThat(count("SELECT COUNT(*) FROM `transaction` WHERE related_order_id=?",id)).isZero();
        service.edit(id,new Note("","ops"));assertThatThrownBy(()->service.edit(id,new Note("","stale"))).isInstanceOf(BusinessException.class);
        String name=key();jdbc.update("INSERT INTO product_sku(product_id,name,price,available_stock,enabled) VALUES(11,?,30,0,TRUE)",name);
        long sku=jdbc.queryForObject("SELECT id FROM product_sku WHERE name=?",Long.class,name);
        jdbc.update("INSERT INTO order_sku_hold(order_id,sku_id) VALUES(?,?)",id,sku);
        remove(id);assertThat(orders.getById(id).getStatus()).isEqualTo("CANCELLED");assertThat(orders.getById(id).getArchived()).isOne();
        assertThat(count("SELECT available_stock FROM product_sku WHERE id=?",sku)).isOne();
        assertThatThrownBy(()->remove(id)).isInstanceOf(BusinessException.class);assertThat(logs(id)).isEqualTo(3);
    }
    @Test void settledAndRefundedCannotBeHiddenEvenWhenBooksAreClosed(){
        long done=draft(),refund=draft();pay(done,"PAID");settlement(done,"RELEASED");
        long payment=pay(refund,"REFUNDED");
        jdbc.update("UPDATE payment SET refund_amount=30,refund_no=?,refund_time=CURRENT_TIMESTAMP WHERE id=?",key(),payment);
        jdbc.update("UPDATE `order` SET status='REFUNDED' WHERE id=?",refund);
        jdbc.update("INSERT INTO refund_request(refund_no,order_id,order_no,user_id,payment_id,amount,reason,status,order_status_before,requester_type,requester_id,completed_at) VALUES(?,?,?,?,?,30,'qa','REFUNDED','PAID','USER',?,CURRENT_TIMESTAMP)",
                key(),refund,orders.getById(refund).getOrderNo(),user,payment,user);
        assertThatThrownBy(() -> remove(done,refund)).isInstanceOf(BusinessException.class);
        reject(done);reject(refund);
        assertThat(orders.getById(done).getStatus()).isEqualTo("CONFIRMED");assertThat(orders.getById(refund).getStatus()).isEqualTo("REFUNDED");
        assertThat(orders.getById(done).getArchived()).isZero();assertThat(orders.getById(refund).getArchived()).isZero();
        assertThat(count("SELECT SUM(l.amount) FROM order_settlement_ledger l JOIN `order` o ON o.id=l.order_id WHERE o.id=?",done)).isEqualTo(30);
        assertThat(count("SELECT SUM(p.refund_amount) FROM payment p JOIN refund_request r ON r.payment_id=p.id WHERE r.order_id=?",refund)).isEqualTo(30);
        assertThat(count("SELECT COUNT(*) FROM `transaction` WHERE related_order_id=?",refund)).isEqualTo(2);
        assertThat(logs(done)).isOne();assertThat(logs(refund)).isOne();
    }
    @Test void mixedBatchAndUnclosedMoneyFailWithoutAnyChanges(){
        long clean=draft(),inflight=draft();pay(inflight,"PAYING");
        assertThatThrownBy(()->remove(clean,inflight)).isInstanceOf(BusinessException.class);
        assertThat(orders.getById(clean).getStatus()).isEqualTo("PENDING_PAYMENT");assertThat(logs(clean)).isOne();
        long active=draft();jdbc.update("UPDATE `order` SET status='IN_PROGRESS' WHERE id=?",active);reject(active);
        long unpaidIncome=draft();pay(unpaidIncome,"PAID");settlement(unpaidIncome,"PENDING");reject(unpaidIncome);
        long missingRefund=draft();pay(missingRefund,"REFUNDED");jdbc.update("UPDATE `order` SET status='REFUNDED' WHERE id=?",missingRefund);reject(missingRefund);
        long review=draft();jdbc.update("INSERT INTO refund_request(refund_no,order_id,order_no,user_id,amount,reason,status,order_status_before,requester_type,requester_id) VALUES(?,?,?,?,30,'qa','CS_REVIEWED','PAID','USER',?)",
                key(),review,orders.getById(review).getOrderNo(),user,user);reject(review);
        long paid=draft();pay(paid,"PAID");reject(paid);
    }
    // Seed isolated read-model inputs directly. The behavior under test is the real GET -> paged SQL,
    // not a lifecycle transition, and assertions never infer visibility from the order status alone.
    private long readModelOrder(int sequence, String status, Long csId, boolean archived) {
        String no=key();
        jdbc.update("INSERT INTO `order`(order_no,user_id,product_id,product_name,game_account,amount,"
                        +"status,cs_id,deleted,created_at) VALUES(?,?,11,'fixture','fixture',30,?,?,?,?)",
                no,user,status,csId,archived?1:0,java.time.LocalDateTime.of(2026,1,1,0,0).plusMinutes(sequence));
        return jdbc.queryForObject("SELECT id FROM `order` WHERE order_no=?",Long.class,no);
    }

    private void refundHistory(long order, String status, boolean active) {
        jdbc.update("INSERT INTO refund_request(refund_no,order_id,order_no,user_id,amount,reason,status,"
                        +"order_status_before,requester_type,requester_id,active_order_id) "
                        +"SELECT ?,id,order_no,user_id,amount,'fixture',?,status,'USER',user_id,? FROM `order` WHERE id=?",
                key(),status,active?order:null,order);
    }

    private com.fasterxml.jackson.databind.JsonNode listPage(String role, String exceptionType, int page, int size) throws Exception {
        var getPage=get("/"+role.toLowerCase(Locale.ROOT)+"/order/list").with(authentication(token(role)))
                .param("userId",Long.toString(user)).param("pageNum",Integer.toString(page)).param("pageSize",Integer.toString(size));
        if(exceptionType!=null)getPage.param("exceptionType",exceptionType);
        byte[] body=mvc.perform(getPage).andExpect(jsonPath("$.code").value(200)).andReturn().getResponse().getContentAsByteArray();
        return new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).required("data");
    }

    @Test void refundHoldCountsDistinctOrdersBeforePaginationAndRespectsCsScope() throws Exception {
        long mine=readModelOrder(1,"REFUNDING",admin,false);
        refundHistory(mine,"REJECTED",false); // old history must neither mask nor multiply the open case
        refundHistory(mine,"PROCESSING",true);
        long pool=readModelOrder(2,"CONFIRMED",null,false);
        refundHistory(pool,"REQUESTED",true);
        long other=readModelOrder(3,"IN_PROGRESS",admin+1,false);
        refundHistory(other,"CS_REVIEWING",true);
        refundHistory(readModelOrder(4,"REFUNDING",admin,true),"PROCESSING",true);

        var adminPage=listPage("ADMIN","REFUND_HOLD",1,1);
        assertThat(adminPage.required("total").asLong()).isEqualTo(3);
        var otherRow=adminPage.required("records").required(0);
        assertThat(otherRow.required("id").asLong()).isEqualTo(other);
        assertThat(otherRow.required("exceptionCodes").asText().split(",")).contains("REFUND_IN_SERVICE","REFUND_HOLD");

        for(int page=1;page<=2;page++) {
            var csPage=listPage("CS","REFUND_HOLD",page,1);
            assertThat(csPage.required("total").asLong()).isEqualTo(2);
            assertThat(csPage.required("records").size()).isOne();
            var row=csPage.required("records").required(0);
            assertThat(row.required("id").asLong()).isEqualTo(page==1 ? pool : mine);
            assertThat(row.required("exceptionCodes").asText().split(",")).contains("REFUND_HOLD");
            if(page==1)assertThat(row.required("exceptionCodes").asText()).contains("UNSETTLED_CONFIRMED");
        }
        var any=listPage("CS","ANY",1,10);
        assertThat(any.required("total").asLong()).isEqualTo(2);
        assertThat(any.required("records").size()).isEqualTo(2);
    }

    @Test void terminalRefundsAndOrderStatusAloneAreNotPendingRefunds() throws Exception {
        for(String status:List.of("REJECTED","ADMIN_REJECTED","CANCELLED"))
            refundHistory(readModelOrder(1,"PAID",admin,false),status,false);
        refundHistory(readModelOrder(2,"REFUNDED",admin,false),"REFUNDED",false);
        readModelOrder(3,"REFUNDING",null,false); // no refund_request, so no application to follow up

        var all=listPage("CS",null,1,10);
        assertThat(all.required("records").size()).isEqualTo(5);
        all.required("records").forEach(row -> assertThat(row.path("exceptionCodes").asText("")).doesNotContain("REFUND_HOLD"));
        var held=listPage("CS","REFUND_HOLD",1,1);
        assertThat(held.required("total").asLong()).isZero();
        assertThat(held.required("records").size()).isZero();
    }

    @Test void roleScopeAndFieldWhitelist() throws Exception {
        long id=draft();
        for(String role:List.of("USER","CS")){
            for(var request:List.of(post("/admin/order/manual"),put("/admin/order/"+id+"/remark"),delete("/admin/order/"+id),post("/admin/order/batch")))
                mvc.perform(request.with(authentication(token(role))).contentType("application/json").content("{}")).andExpect(jsonPath("$.code").value(403));
            login(role);assertThatThrownBy(()->remove(id)).isInstanceOf(BusinessException.class);
        }
        when(permissions.allowed("order.refund")).thenReturn(true);
        for(String path:List.of("/admin/order/","/cs/order/")) {
            mvc.perform(post(path+id+"/refund").with(authentication(token("CS")))).andExpect(jsonPath("$.code").value(200));
        }
        login("ADMIN");
        TenantContext.clear();
        assertThatThrownBy(()->remove(id)).isInstanceOf(BusinessException.class);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Map.of("userId",admin,"userType","ADMIN"),null,List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        assertThatThrownBy(()->remove(id)).isInstanceOf(BusinessException.class); // neither context nor claim
        try(var scope=TenantContext.open("order-qa")){assertThatThrownBy(()->remove(id)).isInstanceOf(BusinessException.class);}
        login("ADMIN");
        try(var scope=TenantContext.open("different")){assertThatThrownBy(()->remove(id)).isInstanceOf(BusinessException.class);}
        TenantContext.open("order-qa");
        when(permissions.forStaff(admin,"ADMIN")).thenReturn(List.of("order.read"));
        assertThatThrownBy(()->remove(id)).isInstanceOf(BusinessException.class);
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper().disable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        assertThatThrownBy(()->mapper.readValue("{\"previousRemark\":\"\",\"remark\":\"x\",\"amount\":0}",Note.class)).isInstanceOf(Exception.class);
    }
    @Test void dispatchAndCancelInBulk(){
        long a=draft(),b=draft();
        String name=key();jdbc.update("INSERT INTO admin(username,password,role) VALUES(?,'test-only','CS')",name);
        long cs=jdbc.queryForObject("SELECT id FROM admin WHERE username=?",Long.class,name);
        when(routing.isActiveCs(cs)).thenReturn(true);
        action(Action.ASSIGN_CS,cs,a,b);assertThat(count("SELECT cs_id FROM `order` WHERE id=?",b)).isEqualTo(cs);
        action(Action.CANCEL,null,a,b);assertThat(orders.getById(a).getStatus()).isEqualTo("CANCELLED");
        assertThat(orders.getById(b).getStatus()).isEqualTo("CANCELLED");
        long c=draft(),d=draft();pay(c,"PAID");pay(d,"PAID");
        jdbc.update("UPDATE `order` SET status='PAID' WHERE id IN (?,?)",c,d);
        String open=key();jdbc.update("INSERT INTO player(openid,nickname,status,is_online) VALUES(?,'qa','ACTIVE',1)",open);
        long player=jdbc.queryForObject("SELECT id FROM player WHERE openid=?",Long.class,open);
        // Fail inside the second per-order write, not just preflight: assignment, progress and audit all roll back.
        when(configs.getConfigValue(com.delta.common.domain.OrderCapacity.KEY,com.delta.common.domain.OrderCapacity.DEFAULT)).thenReturn("1");
        assertThatThrownBy(()->action(Action.ASSIGN_PLAYER,player,c,d)).isInstanceOf(BusinessException.class);
        assertThat(orders.getById(c).getStatus()).isEqualTo("PAID");assertThat(logs(c)).isOne();
        when(configs.getConfigValue(com.delta.common.domain.OrderCapacity.KEY,com.delta.common.domain.OrderCapacity.DEFAULT)).thenReturn("5");
        action(Action.ASSIGN_PLAYER,player,c,d);
        assertThat(orders.getById(c).getPlayerId()).isEqualTo(player);assertThat(orders.getById(d).getStatus()).isEqualTo("ASSIGNED");
        assertThat(logs(c)).isEqualTo(2);
    }

    @Test void singleAdminReassignClearsDesignatedPlayerSoNewPlayerCanAcceptWhileBulkStaysGuarded() {
        long designatedOrder = draft(), otherOrder = draft();
        pay(designatedOrder, "PAID");
        pay(otherOrder, "PAID");
        String openA = key(), openB = key();
        jdbc.update("INSERT INTO player(openid,nickname,status,is_online) VALUES(?,'指定打手A','ACTIVE',1)", openA);
        jdbc.update("INSERT INTO player(openid,nickname,status,is_online) VALUES(?,'改派打手B','ACTIVE',1)", openB);
        long playerA = jdbc.queryForObject("SELECT id FROM player WHERE openid=?", Long.class, openA);
        long playerB = jdbc.queryForObject("SELECT id FROM player WHERE openid=?", Long.class, openB);
        jdbc.update("UPDATE `order` SET status='ASSIGNED',player_id=?,designated_player_id=? WHERE id=?", playerA, playerA, designatedOrder);
        jdbc.update("UPDATE `order` SET status='PAID' WHERE id=?", otherOrder);
        when(configs.getConfigValue(com.delta.common.domain.OrderCapacity.KEY, com.delta.common.domain.OrderCapacity.DEFAULT)).thenReturn("5");

        // Multi-order bulk assign refuses to silently override a customer-designated order.
        assertThatThrownBy(() -> action(Action.ASSIGN_PLAYER, playerB, designatedOrder, otherOrder))
                .isInstanceOf(BusinessException.class).hasMessageContaining("单独改派");
        assertThatThrownBy(() -> action(Action.ASSIGN_PLAYER, playerB, designatedOrder))
                .isInstanceOf(BusinessException.class).hasMessageContaining("单独改派");

        // Single-order admin reassign succeeds, clears designated_player_id, and lets playerB accept cleanly.
        service.assignSingle(designatedOrder, playerB);
        var updated = orders.getById(designatedOrder);
        assertThat(updated.getPlayerId()).isEqualTo(playerB);
        assertThat(updated.getDesignatedPlayerId()).isNull();
        assertThatThrownBy(() -> orders.acceptOrder(designatedOrder, playerA)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> orders.rejectAssign(designatedOrder, playerA, "过时的拒单"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不再指派");
        orders.acceptOrder(designatedOrder, playerB);
        assertThat(orders.getById(designatedOrder).getStatus()).isEqualTo("ACCEPTED");
    }
    @Test void designatedPlayerRejectionReleasesTheOrderForAnotherPlayerThroughCompletion() {
        long id = draft(), former = rescuePlayer(), successor = rescuePlayer();
        long payment = pay(id, "PAID");
        jdbc.update("UPDATE `order` SET status='ASSIGNED',player_id=?,designated_player_id=? WHERE id=?", former, former, id);

        orders.rejectAssign(id, former, "无法履约");
        Order released = orders.getById(id);
        assertThat(released.getStatus()).isEqualTo("PAID");
        assertThat(released.getPlayerId()).isNull();
        assertThat(released.getDesignatedPlayerId()).isNull();
        assertThat(jdbc.queryForObject("SELECT status FROM payment WHERE id=?", String.class, payment)).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT content FROM order_progress WHERE order_id=? AND from_status='ASSIGNED' "
                        + "AND to_status='PAID' AND operator_id=?", String.class, id, former)).contains("已解除原指定打手");
        assertThatThrownBy(() -> orders.acceptOrder(id, former)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> orders.rejectAssign(id, former, "重复拒单")).isInstanceOf(BusinessException.class);

        orders.acceptOrder(id, successor);
        orders.startOrder(id, successor);
        orders.completeOrder(id, successor, "[\"/file/order-rescue-proof.jpg\"]");
        assertThat(orders.getById(id).getStatus()).isEqualTo("COMPLETED");
        assertThat(orders.getById(id).getPlayerId()).isEqualTo(successor);
    }

    @Test void owningCsCanReassignDesignatedOrderButAnotherCsCannot() throws Exception {
        long id = draft(), former = rescuePlayer(), successor = rescuePlayer();
        long owner = rescueCs(), other = rescueCs();
        pay(id, "PAID");
        jdbc.update("UPDATE `order` SET status='ASSIGNED',player_id=?,designated_player_id=?,cs_id=? WHERE id=?",
                former, former, owner, id);
        String path = "/cs/order/" + id + "/assign/" + successor;
        mvc.perform(post(path).with(authentication(csToken(other)))).andExpect(jsonPath("$.code").value(403));
        assertThat(orders.getById(id).getDesignatedPlayerId()).isEqualTo(former);

        mvc.perform(post(path).with(authentication(csToken(owner)))).andExpect(jsonPath("$.code").value(200));
        assertThat(orders.getById(id).getDesignatedPlayerId()).isNull();
        assertThatThrownBy(() -> orders.rejectAssign(id, former, "过时的拒单")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> orders.acceptOrder(id, former)).isInstanceOf(BusinessException.class);
        orders.acceptOrder(id, successor);
        assertThat(orders.getById(id).getStatus()).isEqualTo("ACCEPTED");
        assertThat(orders.getById(id).getPlayerId()).isEqualTo(successor);
    }

    private long rescuePlayer() {
        String openid = key();
        jdbc.update("INSERT INTO player(openid,nickname,status,is_online) VALUES(?,'qa','ACTIVE',1)", openid);
        return jdbc.queryForObject("SELECT id FROM player WHERE openid=?", Long.class, openid);
    }

    private long rescueCs() {
        String name = key();
        jdbc.update("INSERT INTO admin(username,password,role) VALUES(?,'test-only','CS')", name);
        return jdbc.queryForObject("SELECT id FROM admin WHERE username=?", Long.class, name);
    }

    private UsernamePasswordAuthenticationToken csToken(long cs) {
        return new UsernamePasswordAuthenticationToken(Map.of("userId", cs, "userType", "CS", "tenantId", "order-qa"),
                null, List.of(new SimpleGrantedAuthority("ROLE_CS")));
    }

    // Exercise the production request filters, JWT signature, server-side session generation and account stamp.
    // Only the disposable Redis store, registry and trusted platform registration are test doubles.
    @Test void existingStaffSessionWritesOnlyInItsRegisteredDeployment() throws Exception {
        long id=draft();
        Map<String,Object> cache=new HashMap<>();
        doAnswer(i->{cache.put(i.getArgument(0),i.getArgument(1));return null;})
                .when(redis).set(anyString(),any(),anyLong(),any(TimeUnit.class));
        when(redis.get(anyString())).thenAnswer(i->cache.get(i.getArgument(0)));
        String role="qa-"+key();
        jdbc.update("INSERT INTO staff_role(code,name,permissions) VALUES(?,?,'[\"order.manage\"]')",role,"Fixture");
        jdbc.update("INSERT INTO staff_role_member(admin_id,role_code) VALUES(?,?)",admin,role);

        String routedToken=tokens.createToken(admin,"ADMIN");
        TenantContext.clear();
        SecurityContextHolder.clearContext();
        writeThrough(id,routedToken,"routed.test","","shared",200);
        writeThrough(id,routedToken,"unknown.test","shared","wrong",404);
        writeThrough(id,routedToken,"other.test","shared","wrong",401);
        when(registry.isSharedEnabled()).thenReturn(false);
        when(tenantMode.isEnabled()).thenReturn(false);
        String singleToken=tokens.createToken(admin,"ADMIN"); // ordinary existing session: no new JWT claim
        var registered=new InstanceWebUrls(List.of("standalone.test"));
        when(configs.currentWebUrls()).thenReturn(registered);
        writeThrough(id,routedToken,"standalone.test","shared","wrong",401);
        writeThrough(id,singleToken,"unregistered.test","shared","wrong",403);
        when(configs.currentWebUrls()).thenReturn(InstanceWebUrls.NONE);
        writeThrough(id,singleToken,"standalone.test","shared","wrong",403);
        when(configs.currentWebUrls()).thenReturn(registered);

        var roleOnly = new UsernamePasswordAuthenticationToken(Map.of("userId",admin,"userType","ADMIN"),null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        mvc.perform(put("/admin/order/"+id+"/remark").with(authentication(roleOnly))
                .with(r->{r.setServerName("standalone.test");return r;}).contentType("application/json")
                .content("{\"previousRemark\":\"shared\",\"remark\":\"wrong\"}")).andExpect(jsonPath("$.code").value(403));
        var staleDefinition=registry.findById("order-qa").orElseThrow();
        when(registry.allTenants()).thenReturn(List.of(staleDefinition));
        writeThrough(id,singleToken,"standalone.test","shared","wrong",403);
        when(registry.allTenants()).thenReturn(List.of());
        writeThrough(id,singleToken,"standalone.test","shared","single",200);
        when(permissions.forStaff(admin,"ADMIN")).thenReturn(List.of("order.read"));
        writeThrough(id,singleToken,"standalone.test","single","wrong",403);
        when(permissions.forStaff(admin,"ADMIN")).thenReturn(List.of("order.manage"));
        jdbc.update("UPDATE admin SET auth_version=auth_version+1 WHERE id=?",admin);
        writeThrough(id,singleToken,"standalone.test","single","wrong",401);
        assertThat(orders.getById(id).getRemark()).isEqualTo("single");
        assertThat(logs(id)).isEqualTo(3);
    }

    private void writeThrough(long id,String jwt,String host,String previous,String note,int code) throws Exception {
        org.springframework.security.test.context.TestSecurityContextHolder.clearContext();
        mvc.perform(put("/admin/order/"+id+"/remark")
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous())
                .with(r->{r.setServerName(host);return r;})
                .header("Authorization","Bearer "+jwt).header("X-Tenant-Id","order-qa").header("X-Forwarded-Host","standalone.test")
                .contentType("application/json").content(new com.fasterxml.jackson.databind.ObjectMapper()
                        .writeValueAsString(new Note(previous,note)))).andExpect(jsonPath("$.code").value(code));
    }

    @Test void paymentHoldsOrderLockBeforeArchiving() throws Exception {
        long id=draft();var locked=new CountDownLatch(1);var entered=new CountDownLatch(1);var resume=new CountDownLatch(1);
        var pool=Executors.newFixedThreadPool(2);
        try {
            Future<?> payer=pool.submit(()->new TransactionTemplate(transactions).executeWithoutResult(tx->{
                assertThat(orders.getById(id).getStatus()).isEqualTo("PENDING_PAYMENT");
                locked.countDown();
                try {if(!resume.await(6,TimeUnit.SECONDS))throw new AssertionError("timeout");}
                catch(InterruptedException e){throw new AssertionError(e);}
                pay(id,"PAYING");
            }));
            assertThat(locked.await(6,TimeUnit.SECONDS)).isTrue();
            Future<?> archive=pool.submit(()->{TenantContext.open("order-qa");login("ADMIN");entered.countDown();try {remove(id);} finally {reset();}});
            assertThat(entered.await(6,TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(()->archive.get(150,TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            resume.countDown();payer.get(8,TimeUnit.SECONDS);
            assertThatThrownBy(()->archive.get(8,TimeUnit.SECONDS)).hasCauseInstanceOf(BusinessException.class);
            assertThat(orders.getById(id).getArchived()).isZero();
        } finally {resume.countDown();pool.shutdownNow();}
    }
}
