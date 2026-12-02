package com.delta.admin;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.delta.admin.job.PendingIncomeReleaseTask;
import com.delta.admin.listener.SettlementEventListener;
import com.delta.admin.tenant.LocalScheduledFixture;
import com.delta.common.event.OrderConfirmedEvent;
import com.delta.common.exception.BusinessException;
import com.delta.common.job.task.OrderAutoCompleteTask;
import com.delta.common.security.service.StaffPermissions;
import com.delta.common.tenant.LeasedTenantJobs;
import com.delta.finance.service.SettlementRecoveryService;
import com.delta.order.service.OrderService;
import com.delta.order.service.impl.OrderPlayerServiceImpl;
import com.delta.order.service.impl.OrderProgressServiceImpl;
import com.delta.order.service.impl.OrderServiceImpl;
import com.delta.pay.refund.*;
import com.delta.pay.service.impl.TransactionServiceImpl;
import com.delta.player.service.impl.PlayerWalletServiceImpl;
import com.delta.system.service.impl.SysConfigServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import static org.assertj.core.api.Assertions.*;

/** Opt-in only via the owned-container runner. No Boot application/profile, scheduler, channel or Redis connection. */
@SpringJUnitConfig(OrderLifecycleMySqlIT.Config.class)
@Execution(ExecutionMode.SAME_THREAD)
@MockitoBean(types = {com.delta.common.chat.service.ChatSessionService.class,
        com.delta.common.redis.service.RedisService.class, org.springframework.data.redis.core.StringRedisTemplate.class,
        com.delta.common.security.service.VerificationService.class, com.delta.product.service.ProductService.class,
        com.delta.product.service.ProductSkuService.class, com.delta.common.order.SkuStock.class,
        com.delta.order.service.OrderPricingService.class, com.delta.order.service.CouponRedemptionService.class,
        com.delta.pay.service.PaymentService.class})
class OrderLifecycleMySqlIT {
    // Capture actual contender connections, including connections opened by REQUIRES_NEW scheduled work.
    // Never wrap or replace the business transaction to discover its server session.
    static final ThreadLocal<Set<Long>> contenderSessions = new ThreadLocal<>();

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement(proxyTargetClass = true)
    // Package-private collaborator of OrderAutoCompleteTask; don't start the other scheduled jobs.
    @ComponentScan(basePackageClasses = OrderAutoCompleteTask.class, useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*\\.ScheduledFulfillment"))
    @MapperScan({"com.delta.order.mapper","com.delta.player.mapper","com.delta.pay.mapper",
            "com.delta.common.mapper","com.delta.system.mapper"})
    @Import({OrderServiceImpl.class, OrderPlayerServiceImpl.class, OrderProgressServiceImpl.class,
            OrderRefundWorkflowService.class, RefundDecisionPolicy.class, StaffPermissions.class,
            OrderAutoCompleteTask.class, SettlementEventListener.class, PendingIncomeReleaseTask.class,
            SettlementRecoveryService.class, TransactionServiceImpl.class, PlayerWalletServiceImpl.class,
            SysConfigServiceImpl.class, Confirmations.class})
    static class Config {
        @Bean DataSource dataSource() {
            var nonce = System.getenv("LIFECYCLE_QA_OWNER");
            var port = System.getenv("LIFECYCLE_QA_PORT");
            var auth = System.getenv("LIFECYCLE_QA_AUTH");
            if (nonce == null || !nonce.matches("[a-f0-9]{32}") || port == null ||
                    !port.matches("[1-9][0-9]{0,4}") || Integer.parseInt(port) > 65535 || auth == null || auth.isBlank())
                throw new IllegalStateException("Use the owned MySQL fixture runner");
            return new DriverManagerDataSource("jdbc:mysql://127.0.0.1:" + port + "/delta_p2a_" + nonce
                    + "?sslMode=DISABLED&allowPublicKeyRetrieval=true&connectTimeout=5000&socketTimeout=30000",
                    "lifecycle_qa", auth) {
                @Override public Connection getConnection() throws SQLException {
                    var connection = super.getConnection();
                    var sessions = contenderSessions.get();
                    if (sessions != null) {
                        try (var statement = connection.createStatement();
                             var row = statement.executeQuery("SELECT CONNECTION_ID()")) {
                            row.next();
                            sessions.add(row.getLong(1));
                        } catch (SQLException error) {
                            connection.close();
                            throw error;
                        }
                    }
                    return connection;
                }
            };
        }
        @Bean SqlSessionFactory sqlSessionFactory(DataSource db) throws Exception {
            var cfg = new MybatisConfiguration();
            cfg.setMapUnderscoreToCamelCase(true);
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setConfiguration(cfg);
            factory.setDataSource(db);
            return factory.getObject();
        }
        @Bean DataSourceTransactionManager txManager(DataSource db) { return new DataSourceTransactionManager(db); }
        @Bean JdbcTemplate jdbc(DataSource db) { return new JdbcTemplate(db); }
        @Bean ObjectMapper json() { return new ObjectMapper(); }
        @Bean LeasedTenantJobs jobs() { return LocalScheduledFixture.single(); }
    }

    static class Confirmations {
        private final ConcurrentLinkedQueue<Long> ids = new ConcurrentLinkedQueue<>();
        @EventListener public void on(OrderConfirmedEvent event) { ids.add(event.getOrderId()); }
        long count(long id) { return ids.stream().filter(key -> key == id).count(); }
    }

    @Autowired JdbcTemplate db;
    @Autowired DataSourceTransactionManager tx;
    @Autowired OrderService orders;
    @Autowired OrderRefundWorkflowService refunds;
    @Autowired OrderAutoCompleteTask deadline;
    @Autowired PendingIncomeReleaseTask retry;
    @Autowired SettlementEventListener settlement;
    @Autowired Confirmations confirmations;
    @Autowired com.delta.pay.service.PaymentService channel;

    @BeforeEach void ownedDatabase() {
        assertThat(text("SELECT DATABASE()")).isEqualTo("delta_p2a_" + System.getenv("LIFECYCLE_QA_OWNER"));
        assertThat(text("SELECT VERSION()")).startsWith("8.4.");
        assertThat(text("SELECT SUBSTRING_INDEX(CURRENT_USER(),'@',1)")).isEqualTo("lifecycle_qa");
        assertThat(count("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() "
                + "AND engine='InnoDB' AND table_name IN ('order','refund_request','player_wallet',"
                + "'order_settlement_ledger','player_income_settlement')")).isEqualTo(5);
    }

    @Test void refundCommitsFirstAndAcceptWritesOnlyItsDenial(TestInfo test) throws Exception {
        long order = 9201L;
        overlapping(order, () -> request(order), () -> {
            try {
                orders.acceptOrder(order, 9111L);
                fail("refund must block acceptance");
            } catch (BusinessException denial) {
                assertThat(denial.getCode()).isEqualTo(409);
            }
        });
        assertThat(text("SELECT status FROM `order` WHERE id=? AND player_id IS NULL", order)).isEqualTo("PAID");
        assertThat(count("SELECT COUNT(*) FROM refund_request WHERE active_order_id=? AND order_status_before='PAID'", order)).isOne();
        assertThat(count("SELECT COUNT(*) FROM order_player WHERE order_id=?", order)).isZero();
        assertThat(count("SELECT COUNT(*) FROM order_progress WHERE order_id=?", order)).isZero();
        assertThat(count("SELECT COUNT(*) FROM operation_log WHERE operation='ACCEPT_BLOCKED_REFUND' AND target_id=? AND operator_id=9111", order)).isOne();
        receipt(test);
    }

    @Test void acceptCommitsFirstAndRefundSeesAcceptedOrder(TestInfo test) throws Exception {
        long order = 9202L;
        overlapping(order, () -> orders.acceptOrder(order, 9111L), () -> request(order));
        assertThat(text("SELECT status FROM `order` WHERE id=? AND player_id=9111", order)).isEqualTo("ACCEPTED");
        assertThat(count("SELECT COUNT(*) FROM order_player WHERE order_id=? AND player_id=9111 AND role='PRIMARY' AND status='ACCEPTED'", order)).isOne();
        assertThat(count("SELECT COUNT(*) FROM order_progress WHERE order_id=? AND to_status='ACCEPTED'", order)).isOne();
        assertThat(count("SELECT COUNT(*) FROM refund_request WHERE active_order_id=? AND order_status_before='ACCEPTED'", order)).isOne();
        receipt(test);
    }

    @Test void dueOrderWithRefundHasNoConfirmationSideEffects(TestInfo test) throws Exception {
        overlapping(9203, () -> request(9203), deadline::execute);
        deadline.execute(); // replay with the request now visible to the candidate scan
        assertThat(text("SELECT status FROM `order` WHERE id=9203 AND settled=0 AND confirm_time IS NULL")).isEqualTo("COMPLETED");
        for (long order : new long[]{9203,9204}) {
            int expected = order == 9203 ? 0 : 1;
            assertThat(confirmations.count(order)).isEqualTo(expected);
            assertThat(count("SELECT COUNT(*) FROM order_progress WHERE order_id=? AND to_status='CONFIRMED'", order)).isEqualTo(expected);
            assertThat(count("SELECT COUNT(*) FROM system_notification WHERE related_id=? AND receiver_id=9101 AND biz_type='ORDER'", order)).isEqualTo(expected);
        }
        noIncome(9203, 9112);
        assertPendingOnce(9204, 9113);
        receipt(test);
    }

    @Test void rejectionAndConcurrentRetrySettleConfirmedUnsettledOrderOnce(TestInfo test) throws Exception {
        long order = 9205;
        long request = request(order);
        retry.run(); // real compensation scan must skip the active refund
        assertThat(text("SELECT status FROM `order` WHERE id=? AND settled=0", order)).isEqualTo("REFUNDING");
        noIncome(order, 9114);
        overlapping(order, () -> {
            reject(request);
            assertPendingOnce(order, 9114); // the refund-closed listener posted, before the contender can commit
        }, () -> settlement.settleOrder(order));
        reject(request); // same decision idempotency
        retry.run();     // late compensation must not credit again
        assertRejected(order);
        assertThat(confirmations.count(order)).as("do not replay confirmation to recover settlement").isZero();
        assertThat(count("SELECT COUNT(*) FROM order_progress WHERE order_id=? AND from_status='REFUNDING' AND to_status='CONFIRMED'", order)).isOne();
        assertPendingOnce(order, 9114);
        receipt(test);
    }

    @Test void complaintRefundRejectionConfirmsAndPostsOnePendingShare(TestInfo test) {
        long order = 9206;
        long request = refunds.createReviewedForComplaint(order, 9100L, new BigDecimal("100.00"),
                "Fixture arbitration", 9310L).getId();
        orders.arbitrateOrder(order, "FULL_REFUND", 9100L);
        noIncome(order, 9115);
        reject(request);
        reject(request);
        assertThat(text("SELECT result FROM complaint WHERE id=9310 AND status='RESOLVED'")).isEqualTo("REJECT");
        assertThat(confirmations.count(order)).isOne();
        assertRejected(order);
        assertPendingOnce(order, 9115);
        receipt(test);
    }

    private long request(long order) {
        var input = new RefundCreateRequest();
        input.setReason("Fixture refund request");
        input.setClientRequestId("lifecycle-fixture-" + order);
        return refunds.requestByCustomer(order, 9101L, "USER", input).getId();
    }
    private void reject(long request) {
        var input = new RefundDecisionRequest();
        input.setNote("Fixture review decision");
        assertThat(refunds.reject(request, 9100L, "ADMIN", input).getStatus()).isEqualTo("ADMIN_REJECTED");
    }
    private void assertRejected(long order) {
        assertThat(count("SELECT COUNT(*) FROM refund_request WHERE order_id=? AND status='ADMIN_REJECTED' AND active_order_id IS NULL", order)).isOne();
        assertThat(count("SELECT COUNT(*) FROM refund_request_audit a JOIN refund_request r ON r.id=a.refund_request_id "
                + "WHERE r.order_id=? AND a.action='ADMIN_REJECT'", order)).isOne();
        assertThat(count("SELECT COUNT(*) FROM payment WHERE order_id=? AND status='PAID' AND COALESCE(refund_amount,0)=0", order)).isOne();
    }
    private void noIncome(long order, long player) {
        assertThat(count("SELECT COUNT(*) FROM order_settlement_ledger WHERE order_id=?", order)).isZero();
        assertThat(count("SELECT COUNT(*) FROM player_income_settlement WHERE order_id=?", order)).isZero();
        assertThat(count("SELECT COUNT(*) FROM player_wallet WHERE player_id=? AND pending_income=0 AND balance=0", player)).isOne();
    }
    private void assertPendingOnce(long order, long player) {
        assertThat(text("SELECT status FROM `order` WHERE id=? AND settled=1 AND settle_amount=80", order)).isEqualTo("CONFIRMED");
        assertThat(count("SELECT COUNT(*) FROM order_settlement_ledger WHERE order_id=? AND amount=100 AND club_amount=20 AND player_amount=80 AND cs_amount=0", order)).isOne();
        assertThat(count("SELECT COUNT(*) FROM player_income_settlement WHERE order_id=?", order)).isOne();
        assertThat(count("SELECT COUNT(*) FROM player_income_settlement WHERE order_id=? AND player_id=? AND amount=80 AND status='PENDING'", order, player)).isOne();
        assertThat(count("SELECT COUNT(*) FROM player_wallet WHERE player_id=? AND pending_income=80 AND balance=0", player)).isOne();
        assertThat(count("SELECT COUNT(*) FROM `transaction` WHERE related_order_id=? AND type='INCOME'", order)).isZero();
    }

    // Extend only the winner's commit boundary. The loser enters its unmodified service/transaction.
    // Do not release the first connection merely because a Java thread has started: observe InnoDB's wait.
    private void overlapping(long order, Runnable first, Runnable second) throws Exception {
        var pool = Executors.newSingleThreadExecutor();
        var other = new AtomicReference<Future<?>>();
        var sessions = ConcurrentHashMap.<Long>newKeySet();
        // Acquire directly, outside Spring's transaction. Never poll through the locking transaction's JdbcTemplate.
        try (var observer = db.getDataSource().getConnection();
             var query = observer.prepareStatement("SELECT lifecycle_qa_wait_count(?,?,?)")) {
            observer.setAutoCommit(true);
            assertThat(observer.getCatalog()).isEqualTo("delta_p2a_" + System.getenv("LIFECYCLE_QA_OWNER"));
            long observerId;
            try (var stmt = observer.createStatement(); var row = stmt.executeQuery("SELECT CONNECTION_ID()")) {
                row.next();
                observerId = row.getLong(1);
            }
            var template = new TransactionTemplate(tx);
            template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            template.executeWithoutResult(status -> {
                long holder = count("SELECT CONNECTION_ID()");
                assertThat(holder).isNotEqualTo(observerId);
                first.run();
                other.set(pool.submit(() -> {
                    contenderSessions.set(sessions);
                    try { second.run(); }
                    finally { contenderSessions.remove(); }
                }));
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                do {
                    for (long waiter : sessions) {
                        assertThat(waiter).isNotIn(holder, observerId);
                        if (observed(query, holder, waiter, order)) return;
                    }
                    if (other.get().isDone()) {
                        try {
                            other.get().get();
                        } catch (ExecutionException error) {
                            throw new AssertionError("LOSER_FAILED_BEFORE_WAIT", error.getCause());
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new AssertionError("OBSERVER_INTERRUPTED", interrupted);
                        }
                        throw new AssertionError("LOSER_COMPLETED_BEFORE_WAIT");
                    }
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(40));
                } while (System.nanoTime() < until);
                throw new AssertionError("OBSERVER_WAIT_TIMEOUT");
            });
            other.get().get(15, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
            if (!pool.awaitTermination(32, TimeUnit.SECONDS)) throw new AssertionError("Fixture worker did not exit");
        }
    }

    private static boolean observed(PreparedStatement statement, long holder, long waiter, long order) {
        try {
            statement.setLong(1, holder);
            statement.setLong(2, waiter);
            statement.setLong(3, order);
            try (var row = statement.executeQuery()) {
                row.next();
                long edges = row.getLong(1);
                assertThat(edges).isBetween(0L, 1L);
                return edges == 1;
            }
        } catch (SQLException error) {
            throw new AssertionError("OBSERVER_SQL_FAILED", error);
        }
    }
    private String text(String sql, Object... args) { return db.queryForObject(sql, String.class, args); }
    private long count(String sql, Object... args) { return db.queryForObject(sql, Long.class, args); }
    private void receipt(TestInfo test) {
        org.mockito.Mockito.verifyNoInteractions(channel);
        db.update("INSERT INTO lifecycle_qa_case(method) VALUES(?)", test.getTestMethod().orElseThrow().getName());
    }
}
