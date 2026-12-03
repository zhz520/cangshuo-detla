package com.delta.admin;

import com.delta.common.chat.service.ChatSessionService;
import com.delta.common.exception.BusinessException;
import com.delta.common.order.ExpiredOrderCancellation;
import com.delta.common.order.SkuStock;
import com.delta.common.redis.service.RedisService;
import com.delta.common.security.service.RateLimitService;
import com.delta.common.security.service.TokenService;
import com.delta.common.security.service.VerificationService;
import com.delta.order.dto.CreateOrderRequest;
import com.delta.order.entity.Order;
import com.delta.order.service.CouponRedemptionService;
import com.delta.order.service.FlashSaleService;
import com.delta.order.service.OrderPricingService;
import com.delta.order.service.OrderService;
import com.delta.pay.service.TransactionService;
import com.delta.pay.service.impl.TransactionServiceImpl;
import com.delta.product.controller.ProductSkuController;
import com.delta.product.entity.Product;
import com.delta.product.service.ProductService;
import com.delta.product.service.ProductSkuService;
import com.delta.system.service.SysConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes=ProductSkuIntegrationTest.Config.class,properties={
        "spring.profiles.active=test","spring.datasource.type=com.zaxxer.hikari.HikariDataSource",
        "spring.main.allow-bean-definition-overriding=true"
})
@AutoConfigureMockMvc
class ProductSkuIntegrationTest {
    private static final boolean MYSQL="1".equals(System.getenv("DELTA_SKU_MYSQL"));
    static String fixtureCatalog(){
        String owner=System.getenv("DELTA_SKU_FIXTURE_ID");
        if(owner==null || !owner.matches("[a-f0-9]{32}"))throw new IllegalStateException("Expected a fresh owned SKU fixture");
        return "delta_p2a_"+owner;
    }
    static String fixtureUrl(){
        String port=System.getenv("DELTA_SKU_MYSQL_PORT");
        if(port==null || !port.matches("[1-9][0-9]{0,4}") || Integer.parseInt(port)>65535)
            throw new IllegalStateException("Expected a loopback fixture port");
        return "jdbc:mysql://127.0.0.1:"+port+"/"+fixtureCatalog()+"?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=UTF-8";
    }
    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry properties){
        properties.add("spring.datasource.url",()->MYSQL?fixtureUrl():
                "jdbc:h2:mem:sku;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000;NON_KEYWORDS=USER,LEVEL,TRANSACTION");
        properties.add("spring.datasource.driver-class-name",()->MYSQL?"com.mysql.cj.jdbc.Driver":"org.h2.Driver");
        properties.add("spring.datasource.username",()->MYSQL?"delta_sku_qa":"sa");
        properties.add("spring.datasource.password",()->{
            if (!MYSQL) return "";
            String password=System.getenv("DELTA_SKU_MYSQL_PASSWORD");
            if(password==null || password.isBlank()) throw new IllegalStateException("Missing isolated SKU test database password");
            return password;
        });
    }

    @Configuration
    @Import({RewardGrabIntegrationTest.Config.class, ProductSkuController.class,ProductSkuService.class,
            SkuStock.class,ExpiredOrderCancellation.class,FlashSaleService.class,TransactionServiceImpl.class})
    static class Config {}

    @Autowired private JdbcTemplate jdbc;
    @Autowired private MockMvc mvc;
    @Autowired private OrderService orders;
    @Autowired private OrderPricingService pricing;
    @Autowired private CouponRedemptionService coupons;
    @Autowired private ProductSkuService skus;
    @Autowired private ExpiredOrderCancellation expired;
    @Autowired private FlashSaleService flash;
    @MockBean private TokenService tokens;
    @MockBean private VerificationService verification;
    @MockBean private RedisService redis;
    @MockBean private RateLimitService rates;
    @MockBean(name="staffPermissions") private com.delta.common.security.service.StaffPermissions staffPermissions;
    @MockBean private ChatSessionService chats;
    @MockBean private ProductService products;
    @MockBean private com.delta.order.service.PlayerReplaceRequestService replaceRequests;
    @MockBean private com.delta.common.customer.CsRoutingService csRouting;
    @MockBean private StringRedisTemplate redisTemplate;
    @MockBean private SysConfigService configs;

    private long sku,other;
    private ValueOperations<String,String> timeoutKeys;

    @BeforeEach
    void schema() throws Exception {
        if(MYSQL)resetOwnedRows(); else installMemorySchema();
        when(staffPermissions.allowed("product.manage")).thenReturn(true);
        when(configs.getConfigValue(anyString(),anyString())).thenAnswer(invocation->invocation.getArgument(1));
        timeoutKeys=mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(timeoutKeys);
        for(long id:List.of(11L,12L,13L)){
            Product product=new Product();
            product.setId(id);product.setStatus(1);product.setName("测试服务");product.setPrice(new BigDecimal("70.00"));
            when(products.getById(id)).thenReturn(product);
        }
        skus.save(11,input(null,null,"双人·1小时","35.60",1,true));
        skus.save(12,input(null,null,"另一个规格","66.00",3,true));
        sku=skus.manage(11).get(0).id();
        other=skus.manage(12).get(0).id();
    }

    // Native runs get DML only. The launcher creates a new canonical catalog; never drop tables.
    private void resetOwnedRows() throws Exception {
        try(var connection=jdbc.getDataSource().getConnection()){
            assertThat(connection.getMetaData().getDatabaseProductName()).isEqualTo("MySQL");
            assertThat(connection.getCatalog()).isEqualTo(fixtureCatalog());
        }
        assertThat(jdbc.queryForObject("SELECT SUBSTRING_INDEX(CURRENT_USER(),'@',1)",String.class)).isEqualTo("delta_sku_qa");
        var receipts = new ClassPathResource("db/mysql-schema.tsv").getContentAsString(StandardCharsets.UTF_8)
                .lines().filter(line -> line.startsWith("R\tschema_migrations\t"))
                .map(line -> line.split("\t")).map(row -> row[2] + ":" + row[3]).toList();
        assertThat(receipts).isNotEmpty();
        assertThat(jdbc.queryForList("SELECT CONCAT(id,':',checksum) FROM schema_migrations WHERE source='CANONICAL'",String.class))
                .containsExactlyInAnyOrderElementsOf(receipts);
        // All DML is confined to this run's isolated database and synthetic product IDs.
        jdbc.update("DELETE FROM flash_sale_claim WHERE activity_id IN (SELECT id FROM flash_sale_activity WHERE product_id IN (11,12,13))");
        jdbc.update("DELETE FROM flash_sale_activity WHERE product_id IN (11,12,13)");
        jdbc.update("DELETE FROM payment WHERE order_id IN (SELECT id FROM `order` WHERE product_id IN (11,12,13))");
        jdbc.update("DELETE FROM order_sku_hold");
        jdbc.update("DELETE FROM `order` WHERE product_id IN (11,12,13)");
        jdbc.update("DELETE FROM product_sku WHERE product_id IN (11,12,13)");
        jdbc.update("DELETE FROM product WHERE id IN (11,12,13)");
        jdbc.update("INSERT INTO product(id,category_id,name,price,status) VALUES(11,1,'SKU demo',70,1),(12,1,'Other demo',70,1),(13,1,'A standard product',70,1)");
        jdbc.update("INSERT INTO `user`(id,openid,nickname,status) VALUES(7,'sku-fixture-buyer-a','QA A',1),(8,'sku-fixture-buyer-b','QA B',1) ON DUPLICATE KEY UPDATE status=1,deleted=0");
    }

    private void installMemorySchema() throws Exception {
        String foundation=new ClassPathResource("reward-schema.sql").getContentAsString(StandardCharsets.UTF_8);
        // Derive both H2 fixture tables from the same versioned DDL as MySQL; omit engine options only.
        var additions=Files.readString(Path.of("../../deploy/migration/mysql/V002__additions.sql"));
        var stockTables=Pattern.compile("(?ms)^CREATE TABLE IF NOT EXISTS `(?:product_sku|order_sku_hold)` \\(.*?^\\) ENGINE=InnoDB[^;]*;").matcher(additions)
                .results().map(m->m.group().replaceFirst("\\) ENGINE=InnoDB[^;]*;$",");")).toList();
        assertThat(stockTables).hasSize(2);
        String stockSql=String.join("\n",stockTables);
        String extra="""
                CREATE TABLE product(id BIGINT PRIMARY KEY,status INT NOT NULL,deleted INT NOT NULL DEFAULT 0,name VARCHAR(128),flash_sale_auto_status INT,pre_order_notice CLOB, min_order_quantity INT NOT NULL DEFAULT 1, max_order_quantity INT NOT NULL DEFAULT 0,
    virtual_sales INT NOT NULL DEFAULT 0, show_sales BOOLEAN NOT NULL DEFAULT TRUE,
    price_hike_enabled BOOLEAN NOT NULL DEFAULT FALSE, price_hike_step_sales INT,
    price_hike_amount DECIMAL(10,2), price_hike_cap DECIMAL(10,2),
    lucky_wheel_enabled BOOLEAN NOT NULL DEFAULT FALSE, lucky_wheel_id BIGINT);
                INSERT INTO product(id,status,deleted,name) VALUES(11,1,0,'SKU demo'),(12,1,0,'Other demo'),(13,1,0,'A standard product');
                CREATE TABLE user_coupon(id BIGINT AUTO_INCREMENT PRIMARY KEY,template_id BIGINT,user_id BIGINT,status VARCHAR(16),
                  used_order_id BIGINT,claimed_at DATETIME,expires_at DATETIME);
                CREATE TABLE flash_sale_activity (
                  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,name VARCHAR(80),product_id BIGINT,price DECIMAL(12,2),
                  total_stock INT,remaining_stock INT,starts_at DATETIME,ends_at DATETIME,status INT,sync_product_status TINYINT DEFAULT 0,created_at DATETIME DEFAULT CURRENT_TIMESTAMP);
                CREATE TABLE flash_sale_claim (
                  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,activity_id BIGINT,user_id BIGINT,order_id BIGINT,
                  price DECIMAL(12,2),status VARCHAR(20),UNIQUE(activity_id,user_id));
                """;
        String sql=foundation+extra+stockSql+"\nALTER TABLE order_sku_hold ADD COLUMN quantity INT NOT NULL DEFAULT 1;";
        try(var connection=jdbc.getDataSource().getConnection()){
            var resource=new ByteArrayResource(sql.getBytes(StandardCharsets.UTF_8));
            ScriptUtils.executeSqlScript(connection,new EncodedResource(resource,StandardCharsets.UTF_8));
        }
    }

    private ProductSkuService.SaveSku input(Long id,Long rev,String name,String price,long stock,boolean enabled){
        return new ProductSkuService.SaveSku(id,rev,name,new BigDecimal(price),stock,enabled);
    }
    private CreateOrderRequest request(long product,Long skuId,String value){
        var req=new CreateOrderRequest();
        req.setProductId(product);req.setSkuId(skuId);req.setAmount(new BigDecimal(value));req.setSpecInfo("前端伪造价格规格名");
        return req;
    }
    private long stock(){return jdbc.queryForObject("SELECT available_stock FROM product_sku WHERE id=?",Long.class,sku);}
    private long holds(){return jdbc.queryForObject("SELECT COUNT(*) FROM order_sku_hold",Long.class);}
    private String status(long id){return jdbc.queryForObject("SELECT status FROM `order` WHERE id=?",String.class,id);}
    private RequestPostProcessor role(String role,long id){
        return authentication(new UsernamePasswordAuthenticationToken(Map.of("userId",id,"userType",role),null,
                List.of(new SimpleGrantedAuthority("ROLE_"+role))));
    }

    @Test void adminCanSaveAndReadIndependentPriceAndStockButCustomerCannotWrite() throws Exception {
        String body="{\"name\":\"三人·90分钟\",\"price\":48.25,\"stock\":2,\"enabled\":true}";
        mvc.perform(put("/product/11/skus").with(role("USER",7)).contentType("application/json").content(body))
                .andExpect(jsonPath("$.code").value(403));
        when(staffPermissions.allowed("product.manage")).thenReturn(false);
        mvc.perform(put("/product/11/skus").with(role("ADMIN",1)).contentType("application/json").content(body))
                .andExpect(jsonPath("$.code").value(403));
        when(staffPermissions.allowed("product.manage")).thenReturn(true);
        mvc.perform(put("/product/11/skus").with(role("ADMIN",1)).contentType("application/json").content(body))
                .andExpect(jsonPath("$.code").value(200));
        mvc.perform(get("/product/11/skus").with(role("ADMIN",1)))
                .andExpect(jsonPath("$.data[1].price").value(48.25))
                .andExpect(jsonPath("$.data[1].stock").value(2))
                .andExpect(jsonPath("$.data[1].revision").value(1));
        mvc.perform(get("/app/product/11/skus"))
                .andExpect(jsonPath("$.data.required").value(true))
                .andExpect(jsonPath("$.data.items[1].name").value("三人·90分钟"))
                .andExpect(jsonPath("$.data.items[1].revision").doesNotExist());
        mvc.perform(get("/order/quote").param("productId","11").param("skuId",String.valueOf(sku)))
                .andExpect(jsonPath("$.data.baseAmount").value(35.60))
                .andExpect(jsonPath("$.data.amount").value(35.60));
        skus.save(11,input(sku,1L,"双人·1小时","49.50",1,true));
        assertThatThrownBy(()->orders.createOrder(7L,request(11,sku,"35.60"))).hasMessageContaining("价格已变化");
        assertThat(stock()).isEqualTo(1L);
        assertThat(holds()).isZero();
        var product=products.getById(11L);
        skus.applyPublishedPrices(List.of(product));
        assertThat(product.getSkuRequired()).isTrue();
        assertThat(product.getSkuStartingPrice()).isEqualByComparingTo("48.25");
    }


    @Test void quantityAndNoticeAreRequiredAndCancelRestoresTheExactSkuHold() {
        Product p = products.getById(11L);
        p.setMinOrderQuantity(2);
        p.setMaxOrderQuantity(3);
        p.setPreOrderNotice("<p>下单须知</p>");
        String revision = com.delta.product.service.ProductNotice.revision(11L, p.getPreOrderNotice());
        var row = skus.manage(11).get(0);
        skus.save(11,input(sku,row.revision(),row.name(),"35.60",3,true));
        var req = request(11,sku,"71.20");
        req.setQuantity(2);
        assertThatThrownBy(() -> orders.createOrder(7L,req)).hasMessageContaining("最新的下单前提示");
        req.setNoticeRevision(revision);
        req.setQuantity(1);
        assertThatThrownBy(() -> orders.createOrder(7L,req)).hasMessageContaining("至少");
        req.setQuantity(4);
        assertThatThrownBy(() -> orders.createOrder(7L,req)).hasMessageContaining("最多");
        req.setQuantity(2);
        req.setAmount(new BigDecimal("35.60"));
        assertThatThrownBy(() -> orders.createOrder(7L,req)).hasMessageContaining("价格已变化");
        assertThat(stock()).isEqualTo(3);
        assertThat(holds()).isZero();
        req.setAmount(new BigDecimal("71.20"));
        var order = orders.createOrder(7L,req);
        assertThat(order.getQuantity()).isEqualTo(2);
        assertThat(order.getNoticeRevision()).isEqualTo(revision);
        assertThat(order.getAmount()).isEqualByComparingTo("71.20");
        assertThat(stock()).isOne();
        assertThat(jdbc.queryForObject("SELECT quantity FROM order_sku_hold WHERE order_id=?", Integer.class, order.getId())).isEqualTo(2);
        assertThatThrownBy(() -> orders.createOrder(8L,req)).hasMessageContaining("库存不足");
        orders.cancelOrder(order.getId(), 7L);
        assertThat(stock()).isEqualTo(3);
    }

    @Test void dynamicBasePriceChangesOnlyForEffectiveOrdersAndLeavesFlashPriceFixed() {
        Product p = products.getById(13L);
        p.setPriceHikeEnabled(true);
        p.setPriceHikeStepSales(1);
        p.setPriceHikeAmount(new BigDecimal("2.00"));
        p.setPriceHikeCap(new BigDecimal("73.00"));
        p.setVirtualSales(980);
        var initial = orders.createOrder(7L,request(13,null,"70.00"));
        assertThat(pricing.quote(13L,null,null,7L).getUnitPrice()).isEqualByComparingTo("70.00");
        jdbc.update("UPDATE `order` SET status='PAID' WHERE id=?",initial.getId());
        assertThat(pricing.quote(13L,null,null,7L).getUnitPrice()).isEqualByComparingTo("70.00");
        payFixture(initial);
        assertThat(pricing.quote(13L,null,null,8L,null,null,false,2).getAmount()).isEqualByComparingTo("144.00");
        assertThatThrownBy(() -> orders.createOrder(8L,request(13,null,"70.00"))).hasMessageContaining("价格已变化");
        var second = orders.createOrder(8L,request(13,null,"72.00"));
        payFixture(second);
        assertThat(pricing.quote(13L,null,null,7L).getUnitPrice()).isEqualByComparingTo("73.00");
        jdbc.update("UPDATE `order` SET status='REFUNDED' WHERE id=?",initial.getId());
        jdbc.update("UPDATE payment SET status='REFUNDED',refund_amount=10 WHERE order_id=?",initial.getId());
        assertThat(pricing.quote(13L,null,null,7L).getUnitPrice()).isEqualByComparingTo("73.00");
        jdbc.update("UPDATE payment SET refund_amount=amount WHERE order_id=?",initial.getId());
        assertThat(pricing.quote(13L,null,null,7L).getUnitPrice()).isEqualByComparingTo("72.00");
        var saleClock = java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai")).withNano(0);
        flash.save(null,Map.of("productId",13,"name","活动","price",10,"stock",1,"enabled",true,
                "startsAt",saleClock.minusMinutes(1).toString(),
                "endsAt",saleClock.plusHours(1).toString()));
        assertThat(pricing.quote(13L,null,null,7L).getUnitPrice()).isEqualByComparingTo("10.00");
        assertThatThrownBy(() -> pricing.quote(13L,null,null,7L,null,null,false,2)).hasMessageContaining("秒杀商品每单限购 1 件");
    }

    private void payFixture(Order order) {
        jdbc.update("UPDATE `order` SET status='PAID' WHERE id=?", order.getId());
        jdbc.update("INSERT INTO payment (payment_no,order_id,user_id,biz_type,amount,pay_method,status,paid_at)"
                + "VALUES (?,?,?,'ORDER',?,'BALANCE','PAID',CURRENT_TIMESTAMP)",
                "sku-" + order.getId(), order.getId(), order.getUserId(), order.getAmount());
    }

    @Test void invalidSelectionsAndFlashConflictDoNotConsumeInventory() {
        assertThatThrownBy(()->pricing.quote(11L,null,null,7L,null,null,false)).hasMessageContaining("请选择商品规格");
        assertThatThrownBy(()->orders.createOrder(7L,request(11,other,"66.00"))).hasMessageContaining("规格不存在");
        assertThat(pricing.quote(13L,null,null,7L).getAmount()).isEqualByComparingTo("70.00");
        assertThatThrownBy(()->flash.save(null,Map.of("productId",11,"name","活动","price",10,"stock",1,"enabled",true,
                "startsAt",java.time.LocalDateTime.now().minusMinutes(1).withNano(0).toString(),
                "endsAt",java.time.LocalDateTime.now().plusHours(1).withNano(0).toString())))
                .hasMessageContaining("不能启用秒杀");
        assertThat(stock()).isEqualTo(1L);
        assertThat(holds()).isZero();
    }

    @Test void oneOfTwoIndependentBuyersGetsTheLastUnitAndCancelReleasesExactlyOnce() throws Exception {
        var captured=skus.manage(11).get(0);
        var start=new CyclicBarrier(2);
        var pool=Executors.newFixedThreadPool(2);
        try {
            var first=pool.submit(()->purchase(start,7));
            var second=pool.submit(()->purchase(start,8));
            var results=java.util.Arrays.asList(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS));
            assertThat(results.stream().filter(java.util.Objects::nonNull).count()).isEqualTo(1);
            Order winner=results.stream().filter(java.util.Objects::nonNull).findFirst().orElseThrow();
            assertThat(winner.getAmount()).isEqualByComparingTo("35.60");
            assertThat(winner.specInfoForDisplay()).isEqualTo("双人·1小时");
            assertThat(status(winner.getId())).isEqualTo("PENDING_PAYMENT");
            assertThat(stock()).isZero();
            assertThat(holds()).isEqualTo(1L);
            assertThatThrownBy(()->skus.save(11,input(sku,captured.revision(),"双人·1小时","35.60",20,true)))
                    .hasMessageContaining("库存已变化");
            assertThatThrownBy(()->orders.cancelOrder(winner.getId(),winner.getUserId()==7?8L:7L)).hasMessageContaining("订单不存在");
            orders.cancelOrder(winner.getId(),winner.getUserId());
            assertThatThrownBy(()->orders.cancelOrder(winner.getId(),winner.getUserId())).hasMessageContaining("不允许取消");
            assertThat(status(winner.getId())).isEqualTo("CANCELLED");
            assertThat(stock()).isEqualTo(1L);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_sku_hold WHERE released_at IS NOT NULL",Long.class)).isEqualTo(1L);
        }finally{pool.shutdownNow();}
    }

    // Coupon fixtures are identified by a synthetic template id equal to this test's order id.
    private void lockCouponFixture(long order, int daysToExpiry) {
        jdbc.update("INSERT INTO user_coupon(template_id,user_id,status,used_order_id,claimed_at,expires_at) " +
                "VALUES(?,7,'LOCKED',?,CURRENT_TIMESTAMP,?)", order, order, java.time.LocalDateTime.now().plusDays(daysToExpiry));
    }

    private String couponFor(long order) {
        return jdbc.queryForObject("SELECT status FROM user_coupon WHERE template_id=?", String.class, order);
    }

    private void assertReleasedCoupon(long order, String expected) {
        assertThat(couponFor(order)).isEqualTo(expected);
        assertThat(jdbc.queryForObject("SELECT used_order_id FROM user_coupon WHERE template_id=?", Long.class, order)).isNull();
    }

    @Test void adminCancellingAPlainOrderDoesNotReleaseAnotherHoldOrReassignedCoupon() {
        long plain = orders.createOrder(7L, request(13, null, "70.00")).getId();
        long reserved = orders.createOrder(7L, request(11, sku, "35.60")).getId();
        lockCouponFixture(plain, 1);
        orders.cancelPendingByAdmin(plain, 1L);
        assertReleasedCoupon(plain, "AVAILABLE");
        assertThat(stock()).isZero();
        assertThat(holds()).isOne();

        long coupon = jdbc.queryForObject("SELECT id FROM user_coupon WHERE template_id=?", Long.class, plain);
        coupons.lock(7L, coupon, reserved);
        assertThat(expired.cancel(plain)).isFalse();
        assertThatThrownBy(() -> orders.cancelPendingByAdmin(plain, 1L)).isInstanceOf(BusinessException.class);
        assertThat(couponFor(plain)).isEqualTo("LOCKED");
        assertThat(jdbc.queryForObject("SELECT used_order_id FROM user_coupon WHERE id=?", Long.class, coupon)).isEqualTo(reserved);
        orders.cancelOrder(reserved, 7L);
        assertReleasedCoupon(plain, "AVAILABLE");
        assertThat(stock()).isOne();
    }

    @Test void timeoutAndUserCancelShareOneSkuAndCouponRelease() throws Exception {
        long order = orders.createOrder(7L,request(11,sku,"35.60")).getId();
        lockCouponFixture(order, 1);
        jdbc.update("UPDATE `order` SET pay_deadline=? WHERE id=?",java.time.LocalDateTime.now().minusMinutes(2),order);
        var start = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var timeout = pool.submit(() -> { start.await(5,TimeUnit.SECONDS); return expired.cancel(order); });
            var manual = pool.submit(() -> {
                start.await(5,TimeUnit.SECONDS);
                try { orders.cancelOrder(order,7L); return true; }
                catch (BusinessException rejected) {
                    assertThat(rejected).hasMessageContaining("不允许取消");
                    return false;
                }
            });
            assertThat(timeout.get(15,TimeUnit.SECONDS)).isNotEqualTo(manual.get(15,TimeUnit.SECONDS));
        } finally { pool.shutdownNow(); }
        assertThat(expired.cancel(order)).isFalse();
        assertThat(status(order)).isEqualTo("CANCELLED");
        assertThat(stock()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_sku_hold WHERE order_id=? AND released_at IS NOT NULL",Long.class,order)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_progress WHERE order_id=? AND to_status='CANCELLED'",Long.class,order)).isOne();
        assertReleasedCoupon(order,"AVAILABLE");
    }

    private Order purchase(CyclicBarrier start,long userId) throws Exception {
        start.await(5,TimeUnit.SECONDS);
        try{return orders.createOrder(userId,request(11,sku,"35.60"));}
        catch(BusinessException expected){
            assertThat(expected).hasMessageContaining("已售罄");
            return null;
        }
    }

    @Test void lateFailureRollsBackOrderAndStock() {
        long before=jdbc.queryForObject("SELECT COUNT(*) FROM `order`",Long.class);
        doThrow(new IllegalStateException("test failure after hold")).when(timeoutKeys).set(anyString(),anyString(),any(Duration.class));
        assertThatThrownBy(()->orders.createOrder(7L,request(11,sku,"35.60"))).hasMessageContaining("test failure after hold");
        assertThat(stock()).isEqualTo(1L);
        assertThat(holds()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM `order`",Long.class)).isEqualTo(before);
    }

    @Test void deadlineRestoresOnlyUnpaidOrdersEvenWhenSkuIsNoLongerPublished() {
        long order=orders.createOrder(7L,request(11,sku,"35.60")).getId();
        lockCouponFixture(order, -1);
        assertThat(expired.cancel(order)).isFalse();
        assertThat(couponFor(order)).isEqualTo("LOCKED");
        var row=skus.manage(11).get(0);
        skus.save(11,input(sku,row.revision(),row.name(),"35.60",0,false));
        jdbc.update("UPDATE `order` SET pay_deadline=? WHERE id=?",java.time.LocalDateTime.now().minusMinutes(2),order);
        assertThat(expired.cancel(order)).isTrue();
        assertThat(expired.cancel(order)).isFalse();
        assertThat(stock()).isEqualTo(1L);
        assertThat(skus.catalog(11).required()).isTrue();
        assertThat(skus.catalog(11).items()).isEmpty();
        assertReleasedCoupon(order,"EXPIRED");

        row=skus.manage(11).get(0);
        skus.save(11,input(sku,row.revision(),row.name(),"35.60",1,true));
        long paid=orders.createOrder(7L,request(11,sku,"35.60")).getId();
        jdbc.update("UPDATE `order` SET status='PAID',pay_deadline=? WHERE id=?",java.time.LocalDateTime.now().minusMinutes(2),paid);
        assertThat(expired.cancel(paid)).isFalse();
        orders.cancelOrder(paid,7L);
        assertThat(stock()).isZero();
        assertThat(status(paid)).isEqualTo("PAID");
    }
}
