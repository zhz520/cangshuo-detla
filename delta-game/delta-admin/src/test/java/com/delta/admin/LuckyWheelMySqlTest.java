package com.delta.admin;

import static com.delta.marketing.wheel.LuckyWheelModels.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.delta.common.event.BusinessEvent;
import com.delta.common.exception.BusinessException;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantRoutingDataSource;
import com.delta.marketing.listener.LuckyWheelOrderListener;
import com.delta.marketing.service.CouponService;
import com.delta.marketing.wheel.LuckyWheelService;
import com.delta.system.service.SysConfigService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

/** Only connect to a newly initialized MySQL 8.4 fixture on loopback, never a shared database. */
@EnabledIfEnvironmentVariable(named = "DELTA_WHEEL_QA_PORT", matches = "[0-9]{1,5}")
class LuckyWheelMySqlTest {
    @EnableTransactionManagement
    static class Transactions {}

    @Test
    void stockCouponRefundAndTenantBoundariesHoldOnMySql84() throws Exception {
        var alpha = new JdbcTemplate(dataSource("delta_wheel_qa_alpha"));
        var beta = new JdbcTemplate(dataSource("delta_wheel_qa_beta"));
        assertThat(alpha.queryForObject("SELECT VERSION()", String.class)).startsWith("8.4.");
        var source = new TenantRoutingDataSource(Map.of("wheel-alpha", alpha.getDataSource(),
                "wheel-beta", beta.getDataSource()));
        var jdbc = new JdbcTemplate(source);
        var tx = new DataSourceTransactionManager(source);
        var transact = new TransactionTemplate(tx);
        var config = mock(SysConfigService.class);
        when(config.getConfigValue("marketing.coupon.issue_enabled", "false")).thenReturn("true");
        try (var ctx = new AnnotationConfigApplicationContext()) {
            ctx.register(Transactions.class, CouponService.class, LuckyWheelOrderListener.class);
            ctx.registerBean(JdbcTemplate.class, () -> jdbc);
            ctx.registerBean(DataSourceTransactionManager.class, () -> tx);
            ctx.registerBean(SysConfigService.class, () -> config);
            ctx.scan(LuckyWheelService.class.getPackageName());
            ctx.refresh();
            var wheel = ctx.getBean(LuckyWheelService.class);

            TenantContext.runAs("wheel-alpha", () -> {
                var activity = wheel.save(null, input(20, PrizeType.COUPON, 1, 1L));
                alpha.update("UPDATE product SET lucky_wheel_enabled=1,lucky_wheel_id=? WHERE id=1", activity.id());
                for (int i = 1; i <= 15; i++) {
                    int order = i;
                    transact.executeWithoutResult(t -> paid(ctx, jdbc, order));
                }
                // Verified callback replay while still paid must not issue another chance.
                transact.executeWithoutResult(t -> paid(ctx, jdbc, 1));
                assertThat(wheel.forOrder(1, 7).availableChances()).isEqualTo(1);
                assertThatThrownBy(() -> wheel.draw(1, 8)).isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo(404));
                assertThatThrownBy(() -> transact.executeWithoutResult(t -> {
                    paid(ctx, jdbc, 16);
                    throw new IllegalStateException("simulated payment rollback");
                })).isInstanceOf(IllegalStateException.class);
                assertThat(wheel.forOrder(16, 7).availableChances()).isZero();
            });
            var jobs = new ArrayList<Callable<DrawResult>>();
            for (long i = 1; i <= 12; i++) {
                long order = i;
                jobs.add(() -> inAlpha(() -> wheel.draw(order, 7)));
            }
            for (int i = 0; i < 8; i++) jobs.add(() -> inAlpha(() -> wheel.draw(1, 7)));
            var draws = race(jobs);
            assertThat(draws.stream().map(DrawResult::recordId).distinct()).hasSize(12);
            assertThat(draws.subList(12, draws.size())).allMatch(draws.get(0)::equals);
            assertThat(draws.subList(0, 12)).filteredOn(r -> r.type() == PrizeType.COUPON).hasSize(1);
            assertThat(draws.subList(0, 12)).filteredOn(r -> r.type() == PrizeType.NONE).hasSize(11);
            assertThat(count(alpha, "user_coupon")).isEqualTo(1);
            assertThat(alpha.queryForObject("SELECT claimed FROM coupon_template WHERE id=1", Integer.class)).isEqualTo(1);
            assertThat(alpha.queryForObject("SELECT remaining_stock FROM lucky_wheel_prize WHERE type='COUPON'", Integer.class)).isZero();

            TenantContext.runAs("wheel-beta", () -> {
                assertThat(wheel.forOrder(1, 7).availableChances()).isZero();
                assertThat(wheel.customerRecords(7, null, 50)).isEmpty();
                assertThat(wheel.activities(null, 50)).isEmpty();
                assertThatThrownBy(() -> wheel.draw(1, 7)).isInstanceOf(BusinessException.class);
            });
            TenantContext.runAs("wheel-alpha", () -> {
                assertThat(wheel.customerRecords(7, null, 50)).hasSize(12);
                assertThat(wheel.customerRecords(8, null, 50)).isEmpty();
                assertThat(wheel.customerRecords(7, draws.get(0).recordId(), 3))
                        .allMatch(r -> r.recordId() < draws.get(0).recordId());
                transact.executeWithoutResult(t -> refund(ctx, jdbc, 13));
                transact.executeWithoutResult(t -> refund(ctx, jdbc, 13));
                assertThat(wheel.forOrder(13, 7).availableChances()).isZero();
                assertThatThrownBy(() -> wheel.draw(13, 7)).isInstanceOf(BusinessException.class);
                assertThat(jdbc.queryForObject("SELECT status FROM lucky_wheel_chance WHERE order_id=13", String.class))
                        .isEqualTo("VOID");
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM lucky_wheel_chance WHERE order_id=13 AND voided_at IS NOT NULL", Integer.class))
                        .isEqualTo(1);
                jdbc.update("INSERT INTO refund_request(id,refund_no,order_id,order_no,user_id,amount,reason,source_type,requester_type,requester_id,order_status_before,status) VALUES(14,'QA-refund-14',14,'QA-order-14',7,20,'QA','CUSTOMER','USER',7,'PAID','REQUESTED')");
                assertThat(wheel.forOrder(14, 7).availableChances()).isZero();
                assertThatThrownBy(() -> wheel.draw(14, 7)).isInstanceOf(BusinessException.class);
                jdbc.update("UPDATE refund_request SET status='ADMIN_REJECTED' WHERE order_id=14");
                assertThat(wheel.forOrder(14, 7).availableChances()).isEqualTo(1);

                // An approved refund after a draw never creates a new bonus or claws it back.
                transact.executeWithoutResult(t -> refund(ctx, jdbc, 1));
                assertThat(wheel.draw(1, 7)).isEqualTo(draws.get(0));
                assertThat(count(jdbc, "user_coupon")).isEqualTo(1);
            });

            var concurrentRefund = race(List.<Callable<String>>of(
                    () -> inAlpha(() -> {
                        transact.executeWithoutResult(t -> refund(ctx, jdbc, 15));
                        return "REFUNDED";
                    }),
                    () -> inAlpha(() -> {
                        try { wheel.draw(15, 7); return "USED"; }
                        catch (BusinessException e) { assertThat(e.getCode()).isEqualTo(409); return "VOID"; }
                    })));
            assertThat(alpha.queryForObject("SELECT status FROM lucky_wheel_chance WHERE order_id=15", String.class))
                    .isEqualTo(concurrentRefund.get(1));

            TenantContext.runAs("wheel-alpha", () -> {
                var activity = wheel.save(null, input(1, PrizeType.PHYSICAL, 2, null));
                jdbc.update("UPDATE product SET lucky_wheel_id=? WHERE id=1", activity.id());
                for (int order : List.of(17, 18)) transact.executeWithoutResult(t -> paid(ctx, jdbc, order));
            });
            var physical = race(List.<Callable<DrawResult>>of(
                    () -> cappedDraw(wheel, 17), () -> cappedDraw(wheel, 18)))
                    .stream().filter(r -> r != null).toList();
            assertThat(physical).hasSize(1);
            long record = physical.get(0).recordId();
            assertThat(physical.get(0).status()).isEqualTo(RewardStatus.PENDING);
            var fulfillment = race(List.<Callable<WinningRecord>>of(
                    () -> inAlpha(() -> wheel.fulfill(record, 501)), () -> inAlpha(() -> wheel.fulfill(record, 502))));
            assertThat(fulfillment.get(0)).isEqualTo(fulfillment.get(1));
            assertThat(fulfillment.get(0).status()).isEqualTo(RewardStatus.FULFILLED);
            assertThat(fulfillment.get(0).fulfilledBy()).isIn(501L, 502L);
            assertThat(fulfillment.get(0).fulfilledAt()).isNotNull();

            TenantContext.runAs("wheel-alpha", () -> {
                var activity = wheel.save(null, input(10, PrizeType.COUPON, 2, 2L));
                jdbc.update("UPDATE product SET lucky_wheel_id=? WHERE id=1", activity.id());
                transact.executeWithoutResult(t -> paid(ctx, jdbc, 19));
                // Fault after issuing coupon but before recording/consuming the chance; all writes roll back.
                jdbc.execute("CREATE TRIGGER qa_wheel_abort BEFORE INSERT ON lucky_wheel_record FOR EACH ROW "
                        + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='fixture rollback'");
                try {
                    assertThatThrownBy(() -> wheel.draw(19, 7)).isInstanceOf(org.springframework.dao.DataAccessException.class);
                } finally {
                    jdbc.execute("DROP TRIGGER qa_wheel_abort");
                }
                assertThat(wheel.forOrder(19, 7).availableChances()).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT claimed FROM coupon_template WHERE id=2", Integer.class)).isZero();
                assertThat(count(jdbc, "user_coupon")).isEqualTo(1);
                assertThat(jdbc.queryForObject("SELECT remaining_stock FROM lucky_wheel_prize WHERE activity_id=? AND type='COUPON'",
                        Integer.class, activity.id())).isEqualTo(2);
                assertThat(wheel.draw(19, 7).type()).isEqualTo(PrizeType.COUPON);
                transact.executeWithoutResult(t -> paid(ctx, jdbc, 20));
                // The coupon template's own per-user limit blocks a second claim even with wheel stock left.
                assertThat(wheel.draw(20, 7).type()).isEqualTo(PrizeType.NONE);
                assertThat(count(jdbc, "user_coupon")).isEqualTo(2);
            });
        }
    }

    private static int count(JdbcTemplate jdbc, String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private static DriverManagerDataSource dataSource(String db) {
        return new DriverManagerDataSource("jdbc:mysql://127.0.0.1:" + System.getenv("DELTA_WHEEL_QA_PORT") + "/" + db
                + "?sslMode=DISABLED&allowPublicKeyRetrieval=true", "fixture", System.getenv("DELTA_WHEEL_QA_PASSWORD"));
    }

    private static ActivityInput input(int cap, PrizeType type, int stock, Long coupon) {
        return new ActivityInput("QA wheel", true, cap, "QA rules", List.of(
                new PrizeInput(null, "Prize", "", type, coupon, 5, stock, 0),
                new PrizeInput(null, "Thanks", "", PrizeType.NONE, null, 0, 0, 1)));
    }

    private static void paid(AnnotationConfigApplicationContext ctx, JdbcTemplate jdbc, int order) {
        jdbc.update("UPDATE `order` SET status='PAID' WHERE id=?", order);
        jdbc.update("INSERT INTO payment(payment_no,order_id,user_id,amount,pay_method,status,paid_at) "
                + "VALUES(?,?,7,20,'BALANCE','PAID',CURRENT_TIMESTAMP) ON DUPLICATE KEY UPDATE id=id",
                "QA-pay-" + order, order);
        ctx.publishEvent(new BusinessEvent(jdbc, "ORDER_PAID", "USER", 7L, (long) order, "QA paid"));
    }

    private static void refund(AnnotationConfigApplicationContext ctx, JdbcTemplate jdbc, int order) {
        jdbc.update("UPDATE `order` SET status='REFUNDED' WHERE id=?", order);
        jdbc.update("UPDATE payment SET status='REFUNDED',refund_amount=amount,refund_time=CURRENT_TIMESTAMP "
                + "WHERE order_id=?", order);
        ctx.publishEvent(new BusinessEvent(jdbc, "ORDER_REFUNDED", "USER", 7L, (long) order, "QA refund"));
    }

    private static <T> T inAlpha(Callable<T> call) {
        try (var isolation = TenantContext.open("wheel-alpha")) {
            try { return call.call(); }
            catch (RuntimeException e) { throw e; }
            catch (Exception e) { throw new IllegalStateException(e); }
        }
    }

    private static DrawResult cappedDraw(LuckyWheelService wheel, int order) {
        return inAlpha(() -> {
            try { return wheel.draw(order, 7); }
            catch (BusinessException e) {
                assertThat(e.getCode()).isEqualTo(409);
                assertThat(e.getMessage()).contains("上限");
                return null;
            }
        });
    }

    private static <T> List<T> race(List<Callable<T>> jobs) throws Exception {
        var pool = Executors.newFixedThreadPool(Math.min(8, jobs.size()));
        var start = new CountDownLatch(1);
        try {
            var futures = jobs.stream().map(job -> pool.submit(() -> {
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("test start timed out");
                return job.call();
            })).toList();
            start.countDown();
            List<T> values = new ArrayList<>();
            for (var f : futures) values.add(f.get(30, TimeUnit.SECONDS));
            return values;
        } finally {
            pool.shutdownNow();
        }
    }
}
