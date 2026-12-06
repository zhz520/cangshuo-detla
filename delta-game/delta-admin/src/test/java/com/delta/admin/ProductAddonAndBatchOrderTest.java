package com.delta.admin;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.delta.common.chat.service.ChatSessionService;
import com.delta.common.exception.BusinessException;
import com.delta.common.order.SkuStock;
import com.delta.common.redis.service.RedisService;
import com.delta.common.security.service.RateLimitService;
import com.delta.common.security.service.TokenService;
import com.delta.common.security.service.VerificationService;
import com.delta.order.controller.OrderBatchController;
import com.delta.order.dto.CreateOrderRequest;
import com.delta.order.dto.OrderQuote;
import com.delta.order.entity.Order;
import com.delta.order.service.CouponRedemptionService;
import com.delta.order.service.OrderBatchService;
import com.delta.order.service.OrderPricingService;
import com.delta.order.service.OrderService;
import com.delta.order.service.impl.OrderPlayerServiceImpl;
import com.delta.order.service.impl.OrderProgressServiceImpl;
import com.delta.order.service.impl.OrderServiceImpl;
import com.delta.pay.config.WxPayConfiguration;
import com.delta.pay.service.PaymentService;
import com.delta.pay.service.impl.PaymentServiceImpl;
import com.delta.product.controller.ProductAddonController;
import com.delta.product.entity.Product;
import com.delta.product.service.ProductAddonService;
import com.delta.product.service.ProductService;
import com.delta.product.service.ProductSkuService;
import com.delta.system.service.SysConfigService;
import com.delta.user.service.impl.WalletServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(classes = ProductAddonAndBatchOrderTest.Config.class, properties = {
        "spring.profiles.active=test",
        "spring.datasource.url=jdbc:h2:mem:addon_batch;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000;NON_KEYWORDS=USER,LEVEL,TRANSACTION",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.main.allow-bean-definition-overriding=true"
})
class ProductAddonAndBatchOrderTest {

    @Configuration
    @EnableAutoConfiguration(excludeName = "com.alibaba.druid.spring.boot3.autoconfigure.DruidDataSourceAutoConfigure")
    @MapperScan({"com.delta.order.mapper", "com.delta.pay.mapper", "com.delta.user.mapper", "com.delta.common.mapper", "com.delta.system.mapper"})
    @ComponentScan(basePackageClasses = PaymentServiceImpl.class)
    @Import({
            OrderPricingService.class,
            CouponRedemptionService.class,
            OrderServiceImpl.class,
            OrderPlayerServiceImpl.class,
            OrderProgressServiceImpl.class,
            ProductSkuService.class,
            ProductAddonService.class,
            ProductAddonController.class,
            SkuStock.class,
            OrderBatchService.class,
            OrderBatchController.class,
            WalletServiceImpl.class
    })
    static class Config {
        @Bean MybatisPlusInterceptor pagination() {
            var p = new MybatisPlusInterceptor();
            p.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
            return p;
        }
    }

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ProductAddonService addons;
    @Autowired private ProductSkuService skus;
    @Autowired private OrderPricingService pricing;
    @Autowired private OrderService orders;
    @Autowired private OrderBatchService batches;
    @Autowired private PaymentService payments;

    @MockBean private WxPayConfiguration wxPayConfiguration;
    @MockBean private TokenService tokens;
    @MockBean private VerificationService verification;
    @MockBean private RedisService redis;
    @MockBean private RateLimitService rates;
    @MockBean(name = "staffPermissions") private com.delta.common.security.service.StaffPermissions staffPermissions;
    @MockBean private ChatSessionService chats;
    @MockBean private ProductService products;
    @MockBean private com.delta.order.service.PlayerReplaceRequestService replaceRequests;
    @MockBean private com.delta.common.customer.CsRoutingService csRouting;
    @MockBean private StringRedisTemplate redisTemplate;
    @MockBean private SysConfigService configs;

    private long addonVoice;
    private long addonUrgent;
    private long addonDisabled;
    private long skuLowStock;

    @BeforeEach
    void setUp() throws Exception {
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(ops);
        when(configs.getConfigValue(anyString(), anyString())).thenAnswer(inv -> inv.getArgument(1));
        when(configs.getConfigValue(eq("order.purchase_enabled"), anyString())).thenReturn("true");
        when(configs.getConfigValue(eq("membership.enabled"), anyString())).thenReturn("false");
        when(configs.getConfigValue(eq("settlement.commission_rate"), anyString())).thenReturn("0.1");
        when(configs.getConfigValue(eq("settlement.cs_rate"), anyString())).thenReturn("0");
        when(configs.getConfigValue(eq("order.pay_deadline_minutes"), anyString())).thenReturn("30");

        try (var conn = jdbc.getDataSource().getConnection()) {
            ScriptUtils.executeSqlScript(conn, new ClassPathResource("reward-schema.sql"));
            var additions = Files.readString(Path.of("../../deploy/migration/mysql/V002__additions.sql"), StandardCharsets.UTF_8);
            var stockTables = Pattern.compile("(?ms)^CREATE TABLE IF NOT EXISTS `(?:product_sku|order_sku_hold)` \\(.*?^\\) ENGINE=InnoDB[^;]*;")
                    .matcher(additions)
                    .results()
                    .map(m -> m.group().replaceFirst("\\) ENGINE=InnoDB[^;]*;$", ");"))
                    .toList();
            assertThat(stockTables).hasSize(2);
            ScriptUtils.executeSqlScript(conn, new ByteArrayResource(
                    String.join("\n", stockTables).getBytes(StandardCharsets.UTF_8)));
        }
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS product (
                    id BIGINT PRIMARY KEY,
                    category_id BIGINT,
                    name VARCHAR(128),
                    price DECIMAL(10,2),
                    status INT NOT NULL DEFAULT 1,
                    deleted INT NOT NULL DEFAULT 0,
                    min_order_quantity INT NOT NULL DEFAULT 1,
                    max_order_quantity INT NOT NULL DEFAULT 0,
                    price_hike_enabled BOOLEAN DEFAULT FALSE,
                    price_hike_step_sales INT,
                    price_hike_amount DECIMAL(10,2),
                    price_hike_cap DECIMAL(10,2)
                )
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS flash_sale_activity (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    product_id BIGINT NOT NULL,
                    status INT NOT NULL DEFAULT 0,
                    ends_at TIMESTAMP
                )
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS product_addon (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    product_id BIGINT NOT NULL,
                    name VARCHAR(80) NOT NULL,
                    price DECIMAL(10,2) NOT NULL,
                    description VARCHAR(200),
                    sort_order INT NOT NULL DEFAULT 0,
                    enabled BOOLEAN NOT NULL DEFAULT TRUE,
                    revision BIGINT NOT NULL DEFAULT 1,
                    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    UNIQUE (product_id, name)
                )
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS order_batch (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    batch_no VARCHAR(64) NOT NULL UNIQUE,
                    user_id BIGINT NOT NULL,
                    total_amount DECIMAL(10,2) NOT NULL,
                    item_count INT NOT NULL,
                    status VARCHAR(32) NOT NULL DEFAULT 'PENDING_PAYMENT',
                    pay_method VARCHAR(32),
                    pay_deadline TIMESTAMP,
                    paid_at TIMESTAMP,
                    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                )
                """);
        jdbc.execute("DROP TABLE IF EXISTS payment");
        jdbc.execute("""
                CREATE TABLE payment (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    payment_no VARCHAR(64),
                    order_id BIGINT,
                    user_id BIGINT,
                    biz_type VARCHAR(32),
                    amount DECIMAL(10,2),
                    recharge_bonus DECIMAL(10,2),
                    pay_method VARCHAR(32),
                    wx_app_id VARCHAR(64),
                    status VARCHAR(32),
                    wx_transaction_id VARCHAR(64),
                    wx_prepay_id VARCHAR(64),
                    refund_amount DECIMAL(10,2),
                    refund_no VARCHAR(64),
                    refund_reason VARCHAR(255),
                    refund_time TIMESTAMP,
                    paid_at TIMESTAMP,
                    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                )
                """);
        try { jdbc.execute("ALTER TABLE order_sku_hold ADD COLUMN quantity INT NOT NULL DEFAULT 1"); } catch (Exception ignored) {}
        try { jdbc.execute("ALTER TABLE `order` ADD COLUMN addon_info TEXT"); } catch (Exception ignored) {}
        try { jdbc.execute("ALTER TABLE `order` ADD COLUMN addon_amount DECIMAL(10,2) DEFAULT 0.00"); } catch (Exception ignored) {}
        try { jdbc.execute("ALTER TABLE `order` ADD COLUMN preferred_time VARCHAR(120)"); } catch (Exception ignored) {}
        try { jdbc.execute("ALTER TABLE `order` ADD COLUMN batch_no VARCHAR(64)"); } catch (Exception ignored) {}
        try { jdbc.execute("ALTER TABLE `order` ADD COLUMN quantity INT DEFAULT 1"); } catch (Exception ignored) {}
        try { jdbc.execute("ALTER TABLE `order` ADD COLUMN notice_revision VARCHAR(64)"); } catch (Exception ignored) {}

        jdbc.update("DELETE FROM payment");
        jdbc.update("DELETE FROM `transaction`");
        jdbc.update("DELETE FROM order_batch");
        jdbc.update("DELETE FROM order_finance_snapshot");
        jdbc.update("DELETE FROM order_sku_hold");
        jdbc.update("DELETE FROM order_progress");
        jdbc.update("DELETE FROM `order`");
        jdbc.update("DELETE FROM product_addon");
        jdbc.update("DELETE FROM product_sku");
        jdbc.update("DELETE FROM wallet");
        jdbc.update("DELETE FROM `user`");
        jdbc.update("DELETE FROM product");

        jdbc.update("INSERT INTO `user`(id,openid,nickname,status,deleted,is_guest) VALUES (501,'u501','买家A',1,0,0)");
        jdbc.update("INSERT INTO wallet(id,user_id,balance,frozen_amount) VALUES (501,501,500.00,0.00)");
        jdbc.update("INSERT INTO product(id,category_id,name,price,status,deleted) VALUES (101,1,'双排护航',100.00,1,0)");
        jdbc.update("INSERT INTO product(id,category_id,name,price,status,deleted) VALUES (102,1,'段位冲刺',60.00,1,0)");

        Product p1 = new Product(); p1.setId(101L); p1.setName("双排护航"); p1.setPrice(new BigDecimal("100.00")); p1.setStatus(1);
        Product p2 = new Product(); p2.setId(102L); p2.setName("段位冲刺"); p2.setPrice(new BigDecimal("60.00")); p2.setStatus(1);
        when(products.getById(101L)).thenReturn(p1);
        when(products.getById(102L)).thenReturn(p2);

        addons.save(101L, new ProductAddonService.SaveAddon(null, null, "语音指挥", new BigDecimal("15.00"), "全程麦沟通", 1, true));
        addons.save(101L, new ProductAddonService.SaveAddon(null, null, "加急优先", new BigDecimal("25.00"), "优先安排", 2, true));
        addons.save(101L, new ProductAddonService.SaveAddon(null, null, "已停用项", new BigDecimal("10.00"), "", 3, false));
        var list = addons.manage(101L);
        addonVoice = list.get(0).id();
        addonUrgent = list.get(1).id();
        addonDisabled = list.get(2).id();

        skus.save(102L, new ProductSkuService.SaveSku(null, null, "限量档", new BigDecimal("60.00"), 1L, true));
        skuLowStock = skus.manage(102L).get(0).id();
    }

    @Test
    void addonPricingCreatesOrderSnapshotAndRejectsDisabledAddon() {
        OrderQuote quote = pricing.quote(101L, null, null, 501L, null, null, false, 2, List.of(addonVoice, addonUrgent));
        assertThat(quote.getBaseAmount()).isEqualByComparingTo("200.00");
        assertThat(quote.getAddonAmount()).isEqualByComparingTo("40.00");
        assertThat(quote.getAmount()).isEqualByComparingTo("240.00");
        assertThat(quote.getAddons()).hasSize(2);

        CreateOrderRequest req = new CreateOrderRequest();
        req.setProductId(101L);
        req.setQuantity(2);
        req.setAddonIds(List.of(addonVoice, addonUrgent));
        req.setPreferredTime("今晚 20:00");
        req.setAmount(new BigDecimal("240.00"));
        req.setExtraFields(Map.of("大区", "微信区"));

        Order created = orders.createOrder(501L, req);
        Order reloaded = orders.getById(created.getId());
        orders.enrichOrderMetadata(List.of(reloaded));
        assertThat(reloaded.getAmount()).isEqualByComparingTo("240.00");
        assertThat(reloaded.getAddonAmount()).isEqualByComparingTo("40.00");
        assertThat(reloaded.getAddonInfo()).contains("语音指挥").contains("加急优先");
        assertThat(reloaded.getPreferredTime()).isEqualTo("今晚 20:00");

        assertThatThrownBy(() -> pricing.quote(101L, null, null, 501L, null, null, false, 1, List.of(addonDisabled)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("附加服务");
    }

    @Test
    void batchCheckoutAtomicallyRollsBackAndPaysAllChildOrders() {
        var badBatch = new OrderBatchService.CreateBatchRequest(
                List.of(
                        new OrderBatchService.BatchCreateLine(101L, null, 1, List.of(addonVoice), null, null, null, null, new BigDecimal("115.00"), Map.of("游戏ID", "A")),
                        new OrderBatchService.BatchCreateLine(102L, skuLowStock, 2, null, null, null, null, null, new BigDecimal("120.00"), Map.of("游戏ID", "A"))
                ),
                new BigDecimal("235.00"),
                "随时开打",
                null
        );
        assertThatThrownBy(() -> batches.create(501L, badBatch))
                .isInstanceOf(BusinessException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM `order`", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_batch", Integer.class)).isZero();

        var quote = batches.quote(501L, new OrderBatchService.BatchQuoteRequest(List.of(
                new OrderBatchService.BatchQuoteLine(101L, null, 1, List.of(addonVoice), null, null),
                new OrderBatchService.BatchQuoteLine(102L, skuLowStock, 1, null, null, null)
        )));
        assertThat(quote.totalAmount()).isEqualByComparingTo("175.00");
        assertThat(quote.totalQuantity()).isEqualTo(2);

        var created = batches.create(501L, new OrderBatchService.CreateBatchRequest(
                List.of(
                        new OrderBatchService.BatchCreateLine(101L, null, 1, List.of(addonVoice), null, null, null, null, new BigDecimal("115.00"), Map.of("游戏ID", "A")),
                        new OrderBatchService.BatchCreateLine(102L, skuLowStock, 1, null, null, null, null, null, new BigDecimal("60.00"), Map.of("游戏ID", "A"))
                ),
                new BigDecimal("175.00"),
                "今晚 22:00",
                "合单测试"
        ));
        assertThat(created.orders()).hasSize(2);
        assertThat(created.totalAmount()).isEqualByComparingTo("175.00");

        var paidPayments = payments.createBatchBalancePayment(created.batchNo(), 501L);
        assertThat(paidPayments).hasSize(2);
        BigDecimal remaining = jdbc.queryForObject("SELECT balance FROM wallet WHERE user_id=501", BigDecimal.class);
        assertThat(remaining).isEqualByComparingTo("325.00");
        var detail = batches.detail(created.batchNo(), 501L);
        assertThat(detail.status()).isEqualTo("PAID");
        assertThat(detail.orders()).allSatisfy(o -> assertThat(o.getStatus()).isEqualTo("PAID"));
    }
}
