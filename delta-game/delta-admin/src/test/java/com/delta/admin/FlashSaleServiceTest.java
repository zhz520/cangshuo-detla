package com.delta.admin;

import com.delta.common.exception.BusinessException;
import com.delta.order.service.FlashSaleService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.delta.common.tenant.LeasedTenantJobs;
import com.delta.common.tenant.TenantScheduler;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.HashMap;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FlashSaleServiceTest {
    private JdbcTemplate jdbc;
    private FlashSaleService service;
    private TransactionTemplate tx;
    private Instant now;
    private static final Instant START = Instant.parse("2026-11-12T02:00:00Z");

    @BeforeEach
    void setUp() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:flash_sale;MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS flash_sale_claim");
        jdbc.execute("DROP TABLE IF EXISTS flash_sale_activity");
        jdbc.execute("DROP TABLE IF EXISTS `order`");
        jdbc.execute("DROP TABLE IF EXISTS product");
        jdbc.execute("CREATE TABLE product(id BIGINT PRIMARY KEY,name VARCHAR(100),status INT,deleted INT DEFAULT 0,price DECIMAL(12,2),flash_sale_auto_status INT,cover_image VARCHAR(512))");
        jdbc.update("INSERT INTO product(id,name,status,deleted,price) VALUES(1,'测试商品',1,0,100)");
        jdbc.update("INSERT INTO product(id,name,status,deleted,price) VALUES(2,'无关商品',1,0,100),(3,'测试草稿',0,0,100)");
        jdbc.execute("CREATE TABLE flash_sale_activity(id BIGINT AUTO_INCREMENT PRIMARY KEY,name VARCHAR(80),product_id BIGINT,price DECIMAL(12,2)," +
                "total_stock INT,remaining_stock INT,starts_at TIMESTAMP,ends_at TIMESTAMP,status INT,sync_product_status TINYINT DEFAULT 0,created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE flash_sale_claim(id BIGINT AUTO_INCREMENT PRIMARY KEY,activity_id BIGINT,user_id BIGINT,order_id BIGINT," +
                "price DECIMAL(12,2),status VARCHAR(16),created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,UNIQUE(activity_id,user_id))");
        jdbc.execute("CREATE TABLE `order`(id BIGINT PRIMARY KEY,status VARCHAR(32),pay_deadline TIMESTAMP)");
        var manager = new DataSourceTransactionManager(dataSource);
        tx = new TransactionTemplate(manager);
        now = START;
        var jobs = mock(LeasedTenantJobs.class);
        @SuppressWarnings("unchecked") var provider = (ObjectProvider<LeasedTenantJobs>) mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(jobs);
        doAnswer(call -> {
            ((TenantScheduler.TenantTask) call.getArgument(1)).run();
            return null;
        }).when(jobs).run(anyString(), any());
        service = new FlashSaleService(jdbc, mock(com.delta.product.service.ProductSkuService.class), provider, manager,
                new Clock() {
                    @Override public Instant instant() { return now; }
                    @Override public ZoneId getZone() { return ZoneId.of("Asia/Shanghai"); }
                    @Override public Clock withZone(ZoneId zone) { return this; }
                });
    }

    @Test
    void homeUsesCurrentCatalogPriceCoverAndRealActivityInventory() {
        String cover = "/file/2026/10/24/ab2defab2defab2defab2defab2defab.webp";
        jdbc.update("UPDATE product SET price=41.25,cover_image=? WHERE id=1", cover);
        var campaign = window(1, 0, 60, false);
        campaign.put("stock", 2);
        long id = save(null, campaign);
        var home = service.home();
        assertThat(home.serverNow()).isEqualTo(START.toEpochMilli());
        var item = home.items().get(0);
        assertThat(item.id()).isEqualTo(id);
        assertThat(item.productId()).isEqualTo(1);
        assertThat(item.productImage()).isEqualTo(cover);
        assertThat(item.originalPrice()).isEqualByComparingTo("41.25");
        assertThat(item.price()).isEqualByComparingTo("9.90");
        assertThat(item.totalStock()).isEqualTo(2);
        assertThat(item.remainingStock()).isEqualTo(2);
        assertThat(item.soldCount()).isZero();
        assertThat(item.state()).isEqualTo("LIVE");
        assertThat(item.published()).isTrue();
        assertThat(item.startsAtMs()).isEqualTo(START.toEpochMilli());
        assertThat(item.endsAtMs()).isEqualTo(START.plusSeconds(60).toEpochMilli());
        service.attachOrder(service.reserveIfActive(7L, 1L), 99L);
        assertThat(service.home().items().get(0).soldCount()).isEqualTo(1);
        service.attachOrder(service.reserveIfActive(8L, 1L), 100L);
        assertThat(service.home().items().get(0).state()).isEqualTo("SOLD_OUT");
        jdbc.update("UPDATE product SET deleted=1 WHERE id=1");
        assertThat(service.home().items()).isEmpty();
    }

    @Test
    void reservesOnceAndPersistsFlashPrice() {
        LocalDateTime now = LocalDateTime.ofInstant(this.now, ZoneId.of("Asia/Shanghai"));
        Map<String, Object> created = service.save(null, Map.of(
                "name", "秒杀测试", "productId", 1, "price", "9.90", "stock", 2,
                "startsAt", now.minusMinutes(1).withNano(0).toString(), "endsAt", now.plusHours(1).withNano(0).toString(), "enabled", true));
        long id = ((Number) created.get("id")).longValue();
        assertThat(service.activeForProduct(1L, 7L))
                .containsEntry("active", true).containsEntry("remainingStock", 2).containsEntry("claimed", false);
        assertThat(service.activeForProduct(2L, null)).containsEntry("active", false);
        assertThat(service.activePrice(1L, 7L)).isEqualByComparingTo(new BigDecimal("9.90"));
        var reservation = service.reserveIfActive(7L, 1L);
        service.attachOrder(reservation, 99L);
        assertThat(jdbc.queryForObject("SELECT price FROM flash_sale_claim WHERE order_id=99", BigDecimal.class))
                .isEqualByComparingTo("9.90");
        assertThat(service.activeForProduct(1L, 7L)).containsEntry("claimed", true).containsEntry("remainingStock", 1);
        assertThat(jdbc.queryForObject("SELECT remaining_stock FROM flash_sale_activity WHERE id=?", Integer.class, id)).isEqualTo(1);
        assertThatThrownBy(() -> service.reserveIfActive(7L, 1L)).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.getCode()).isEqualTo(409));
    }

    @Test
    void syncWindowUsesTheSameInclusiveStartAndExclusiveEndBeforeThePatrol() {
        now = START.minusSeconds(1);
        save(null, window(1, 0, 60, true));
        assertThat(service.activeForProduct(1L, null)).containsEntry("state", "UPCOMING")
                .containsEntry("active", false).containsEntry("purchaseRestricted", true)
                .containsEntry("nextTransitionAt", START.toEpochMilli());
        assertThat(service.list().get(0)).containsEntry("state", "UPCOMING");
        assertThatThrownBy(() -> service.activePrice(1L, 7L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.reserveIfActive(7L, 1L)).isInstanceOf(BusinessException.class);

        now = START;
        assertThat(service.activeForProduct(1L, null)).containsEntry("state", "LIVE").containsEntry("active", true);
        assertThat(service.list().get(0)).containsEntry("state", "LIVE");
        assertThat(service.activePrice(1L, 7L)).isEqualByComparingTo("9.90");
        service.syncVisibility();
        assertThat(status(1)).isEqualTo(1);
        now = START.plusSeconds(60).minusMillis(1);
        assertThat(service.activeForProduct(1L, null)).containsEntry("active", true);

        for (int second : new int[]{60, 61}) {
            now = START.plusSeconds(second);
            assertThat(service.activeForProduct(1L, null)).containsEntry("active", false).containsEntry("state", "ENDED");
            assertThat(service.list().get(0)).containsEntry("state", "ENDED");
            assertThat(service.home().items()).isEmpty();
            assertThatThrownBy(() -> service.activePrice(1L, 7L)).isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> service.reserveIfActive(7L, 1L)).isInstanceOf(BusinessException.class);
        }
        assertThat(status(1)).isEqualTo(1); // the expired product was still persisted as published
        service.syncVisibility();
        assertThat(status(1)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM flash_sale_claim", Integer.class)).isZero();
    }

    @Test
    void soldOutSharedCampaignRejectsNormalPriceUntilEndAndKeepsItsSnapshot() {
        long id = save(null, window(1, 0, 60, false));
        service.attachOrder(service.reserveIfActive(7L, 1L), 101L);
        assertThat(service.activeForProduct(1L, null)).containsEntry("state", "SOLD_OUT").containsEntry("active", true);
        assertThatThrownBy(() -> service.activePrice(1L, 8L)).hasMessageContaining("已抢完");
        assertThatThrownBy(() -> service.reserveIfActive(8L, 1L)).hasMessageContaining("已抢完");
        now = START.plusSeconds(60);
        assertThat(service.activePrice(1L, 8L)).isNull();
        assertThat(service.reserveIfActive(8L, 1L)).isNull();
        var change = window(1, 0, 60, false);
        change.put("price", "19.90");
        save(id, change);
        assertThat(jdbc.queryForObject("SELECT price FROM flash_sale_claim WHERE order_id=101", BigDecimal.class))
                .isEqualByComparingTo("9.90");
    }

    @Test
    void optedInSyncTransitionsWithTouchingWindowsAndDoesNotWriteOtherProducts() {
        now = START.minusSeconds(1);
        save(null, window(1, 0, 60, true));
        save(null, window(1, 60, 120, true));
        assertThatThrownBy(() -> save(null, window(1, 59, 121, true))).hasMessageContaining("时间重叠");
        assertThat(status(1)).isZero();
        assertThat(status(2)).isEqualTo(1);
        assertThat(autoStatus(2)).isNull();

        now = START;
        // Read paths use the window without writing the product, even before the next patrol.
        assertThat(service.activeForProduct(1L, null)).containsEntry("active", true);
        assertThat(status(1)).isZero();
        service.syncVisibility();
        assertThat(status(1)).isEqualTo(1);
        now = START.plusSeconds(60);
        service.syncVisibility();
        assertThat(status(1)).isEqualTo(1);
        assertThat(service.list()).extracting(row -> row.get("state")).containsExactlyInAnyOrder("LIVE", "ENDED");
        now = START.plusSeconds(120);
        service.syncVisibility();
        assertThat(status(1)).isZero();
        now = START.plusSeconds(121);
        service.syncVisibility();
        assertThat(autoStatus(1)).isZero();
        assertThat(status(1)).isZero();
        assertThat(status(2)).isEqualTo(1);
    }

    @Test
    void manualVisibilityAndDisablingSyncAreRespected() {
        long first = save(null, window(1, 0, 60, true));
        save(null, window(3, 0, 60, true)); // a draft may be published by explicit opt-in
        assertThat(status(3)).isEqualTo(1);
        jdbc.update("UPDATE product SET status=0 WHERE id=3");
        service.syncVisibility();
        assertThat(autoStatus(3)).isEqualTo(-1);
        assertThat(service.activeForProduct(3L, null)).containsEntry("active", false);
        var updated = window(1, 0, 60, false);
        save(first, updated);
        assertThat(autoStatus(1)).isNull();
        now = START.plusSeconds(60);
        service.syncVisibility();
        assertThat(status(1)).isEqualTo(1);
        assertThat(status(3)).isZero();
        assertThat(service.activePrice(1L, 7L)).isNull();
    }

    @Test
    void simultaneousSyncedAndOrdinarySchedulesAreRejectedRatherThanUnpublishingAnOrdinaryProduct() {
        save(null, window(1, 0, 60, false));
        assertThatThrownBy(() -> save(null, window(1, 60, 120, true))).hasMessageContaining("相同的上下架设置");
        now = START.plusSeconds(61);
        assertThat(status(1)).isEqualTo(1);
        assertThat(autoStatus(1)).isNull();
        assertThat(service.activeForProduct(1L, null)).containsEntry("purchaseRestricted", false);
    }

    @Test
    void releaseIsOnceOnlyAndNeverChangesAnOrderStatusOrPrice() {
        save(null, window(1, 0, 60, false));
        service.attachOrder(service.reserveIfActive(7L, 1L), 101L);
        jdbc.update("INSERT INTO `order` VALUES(101,'PENDING_PAYMENT',CURRENT_TIMESTAMP)");
        service.releaseExpired();
        assertThat(service.activeForProduct(1L, null)).containsEntry("remainingStock", 0);
        jdbc.update("UPDATE `order` SET status='CANCELLED' WHERE id=101");
        service.releaseExpired();
        service.releaseExpired();
        assertThat(service.activeForProduct(1L, null)).containsEntry("remainingStock", 1);
        assertThat(jdbc.queryForObject("SELECT price FROM flash_sale_claim WHERE order_id=101", BigDecimal.class))
                .isEqualByComparingTo("9.90");
    }

    @Test
    void releaseRequiresAnExistingCancelledOrderNotAPaidRefundOrMissingOrder() {
        var campaign = window(1, 0, 60, false);
        campaign.put("stock", 3);
        save(null, campaign);
        for (long id : java.util.List.of(101L, 102L, 103L)) {
            service.attachOrder(service.reserveIfActive(id, 1L), id);
        }
        jdbc.update("INSERT INTO `order` VALUES(101,'PAID',CURRENT_TIMESTAMP),(102,'REFUNDED',CURRENT_TIMESTAMP)");
        service.releaseExpired();
        assertThat(jdbc.queryForObject("SELECT remaining_stock FROM flash_sale_activity", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM flash_sale_claim WHERE status='ORDERED'", Integer.class)).isEqualTo(3);
    }

    private long save(Long id, Map<String, Object> body) {
        return tx.execute(status -> (Long) service.save(id, body).get("id"));
    }

    private Map<String, Object> window(int productId, int start, int end, boolean sync) {
        var zone = ZoneId.of("Asia/Shanghai");
        return new HashMap<>(Map.of("name", "测试秒杀", "productId", productId, "price", "9.90", "stock", 1,
                "startsAt", LocalDateTime.ofInstant(START.plusSeconds(start), zone).toString(),
                "endsAt", LocalDateTime.ofInstant(START.plusSeconds(end), zone).toString(),
                "enabled", true, "syncProductStatus", sync));
    }

    private int status(long id) {
        return jdbc.queryForObject("SELECT status FROM product WHERE id=?", Integer.class, id);
    }

    private Integer autoStatus(long id) {
        return jdbc.queryForObject("SELECT flash_sale_auto_status FROM product WHERE id=?", Integer.class, id);
    }
}
