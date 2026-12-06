package com.delta.admin;

import com.delta.admin.service.UserManagementService;
import com.delta.common.event.BusinessEvent;
import com.delta.common.event.OrderConfirmedEvent;
import com.delta.common.exception.BusinessException;
import com.delta.marketing.listener.InviteRewardListener;
import com.delta.marketing.listener.InviteRewardRefundListener;
import com.delta.order.service.OrderService;
import com.delta.pay.service.PaymentService;
import com.delta.player.service.WithdrawService;
import com.delta.system.service.SysConfigService;
import com.delta.user.service.InviteService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@EnabledIfEnvironmentVariable(named = "ACCOUNT_CLOSURE_INVITE_MYSQL", matches = "1")
@SpringBootTest(classes = AccountClosureInviteChainTest.Config.class)
@Import(InviteService.class)
class AccountClosureInviteMySqlTest {
    @DynamicPropertySource
    static void mysql(DynamicPropertyRegistry props) {
        String port = System.getenv().getOrDefault("TEST_MYSQL_PORT", "3306");
        if (!port.matches("[0-9]{1,5}")) throw new IllegalArgumentException("Invalid isolated MySQL port");
        props.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:" + port
                + "/closure_invite_qa?sslMode=DISABLED&allowPublicKeyRetrieval=true");
        props.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        props.add("spring.datasource.username", () -> "root");
        props.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_MYSQL_PASSWORD", ""));
        props.add("spring.datasource.type", () -> "com.zaxxer.hikari.HikariDataSource");
        props.add("spring.main.allow-bean-definition-overriding", () -> "true");
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager tx;
    @Autowired UserManagementService management;
    @Autowired InviteRewardListener rewardListener;
    @Autowired InviteRewardRefundListener refundListener;
    @Autowired InviteService inviteService;
    @MockBean OrderService orders;
    @MockBean PaymentService payments;
    @MockBean WithdrawService withdraws;
    @MockBean SysConfigService configs;

    @Test
    void canonicalInnoDbReferralClosureSerializesBothCommitOrders() throws Exception {
        assertThat(jdbc.queryForObject("SELECT @@transaction_isolation", String.class)).isEqualTo("REPEATABLE-READ");
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND ENGINE='InnoDB'
                AND table_name IN ('user','wallet','invite_relation','invite_reward','invite_reward_debt')
                """, Integer.class)).isEqualTo(5);
        when(configs.getConfigValue("marketing.invite.enabled", "false")).thenReturn("true");
        when(configs.getConfigValue("marketing.invite.reward_amount", "10")).thenReturn("10");

        var a = seed(910, 0, true);
        overlap("delete → confirm", false, () -> management.delete(a.inviter()), () -> confirm(a));
        assertThat(status("invite_relation", "invitee_id", a.invitee())).isEqualTo("CANCELLED");
        assertThat(count("invite_reward", "inviter_id", a.inviter())).isZero();
        assertThat(count("`transaction`", "user_id", a.inviter())).isZero();
        assertThat(balance(a)).isEqualByComparingTo("0");

        var b = seed(920, 0, true);
        overlap("confirm → delete", true, () -> confirm(b), () -> reject(409, "余额", () -> management.delete(b.inviter())));
        assertThat(status("invite_reward", "inviter_id", b.inviter())).isEqualTo("PAID");
        assertThat(balance(b)).isEqualByComparingTo("10");

        var c = seed(930, 3, true);
        paidReward(c, 3);
        overlap("refund → delete", true, () -> refund(c), () -> reject(409, "邀请返利欠款", () -> management.delete(c.inviter())));
        assertThat(status("invite_reward_debt", "inviter_id", c.inviter())).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT amount FROM invite_reward_debt WHERE inviter_id=?", BigDecimal.class, c.inviter()))
                .isEqualByComparingTo("7");
        assertThat(balance(c)).isEqualByComparingTo("0");

        var d = seed(940, 0, true);
        paidReward(d, 0);
        overlap("delete → later refund", false, () -> management.delete(d.inviter()), () -> refund(d));
        refundListener.onOrderRefunded(refundEvent(d));
        assertThat(status("invite_reward", "inviter_id", d.inviter())).isEqualTo("REVOKED");
        assertThat(status("invite_relation", "invitee_id", d.invitee())).isEqualTo("REFUNDED");
        assertThat(status("invite_reward_debt", "inviter_id", d.inviter())).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT recovered_at IS NOT NULL FROM invite_reward_debt WHERE inviter_id=?", Integer.class, d.inviter()))
                .isEqualTo(1);
        assertThat(count("`transaction`", "user_id", d.inviter())).isEqualTo(2);
        assertThat(balance(d)).isEqualByComparingTo("0");

        var e = seed(950, 0, true);
        paidReward(e, 0);
        jdbc.update("""
                INSERT INTO refund_request(refund_no,order_id,order_no,user_id,amount,reason,status,order_status_before,requester_type,requester_id,active_order_id)
                VALUES('qa-approved',?,?,?,50,'QA','ADMIN_APPROVED','CONFIRMED','USER',?,?)
                """, e.order(), "qa-" + e.order(), e.invitee(), e.invitee(), e.order());
        asAdmin(() -> reject(409, "退款或投诉", () -> management.delete(e.inviter())));
        assertThat(jdbc.queryForObject("SELECT deleted FROM `user` WHERE id=?", Integer.class, e.inviter())).isZero();
        assertThat(status("invite_reward", "inviter_id", e.inviter())).isEqualTo("PAID");
        System.out.println("InnoDB gate: ADMIN_APPROVED blocks closure");

        var f = seed(960, 0, false);
        jdbc.update("INSERT INTO invite_code(user_id,code) VALUES(?,?)", f.inviter(), f.code());
        overlap("delete → bind", true, () -> management.delete(f.inviter()),
                () -> reject(404, "邀请码", () -> inviteService.bind(f.invitee(), f.code())));
        assertThat(count("invite_relation", "inviter_id", f.inviter())).isZero();
    }

    private record Actors(long inviter, long invitee, long order, String code) {}

    private Actors seed(long key, int balance, boolean confirmedOrder) {
        var a = new Actors(key, key + 1, key + 2, "QA" + String.valueOf(key).replace('0', '7') + "XYZ");
        jdbc.update("INSERT INTO `user`(id,openid,nickname) VALUES(?,?, 'QA inviter'),(?,?, 'QA invitee')",
                a.inviter(), "qa-" + a.inviter(), a.invitee(), "qa-" + a.invitee());
        jdbc.update("INSERT INTO wallet(user_id,balance,frozen_amount) VALUES(?,?,0)", a.inviter(), balance);
        if (confirmedOrder) {
            jdbc.update("INSERT INTO `order`(id,order_no,user_id,product_id,product_name,amount,game_account,status) VALUES(?,?,?,1,'QA',50,'qa','CONFIRMED')",
                    a.order(), "qa-" + a.order(), a.invitee());
            jdbc.update("INSERT INTO invite_relation(inviter_id,invitee_id,code) VALUES(?,?,?)", a.inviter(), a.invitee(), a.code());
        }
        return a;
    }

    private void paidReward(Actors a, int balance) {
        jdbc.update("UPDATE invite_relation SET status='REWARDED' WHERE invitee_id=?", a.invitee());
        jdbc.update("INSERT INTO invite_reward(inviter_id,invitee_id,order_id,amount,status) VALUES(?,?,?,10,'PAID')",
                a.inviter(), a.invitee(), a.order());
        jdbc.update("""
                INSERT INTO `transaction`(type,user_type,user_id,amount,balance_before,balance_after,related_order_id)
                VALUES('INVITE_REWARD','USER',?,10,0,10,?),('ADMIN_DEDUCT','USER',?,?,10,?,NULL)
                """, a.inviter(), a.order(), a.inviter(), 10 - balance, balance);
    }

    private void confirm(Actors a) {
        rewardListener.onConfirmed(new OrderConfirmedEvent(this, a.order(), "SYSTEM"));
    }

    private void refund(Actors a) {
        jdbc.update("UPDATE `order` SET status='REFUNDED' WHERE id=?", a.order());
        jdbc.update("""
                INSERT INTO payment(order_id,amount,refund_amount,status,payment_no,user_id,biz_type,pay_method)
                VALUES(?,50,50,'REFUNDED',?,?,'ORDER','BALANCE')
                """, a.order(), "qa-pay-" + a.order(), a.invitee());
        refundListener.onOrderRefunded(refundEvent(a));
    }

    private BusinessEvent refundEvent(Actors a) {
        return new BusinessEvent(this, "ORDER_REFUNDED", "USER", a.invitee(), a.order(), "QA refund");
    }

    private String status(String table, String column, long id) {
        return jdbc.queryForObject("SELECT status FROM " + table + " WHERE " + column + "=?", String.class, id);
    }

    private int count(String table, String column, long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE " + column + "=?", Integer.class, id);
    }

    private BigDecimal balance(Actors a) {
        return jdbc.queryForObject("SELECT balance FROM wallet WHERE user_id=?", BigDecimal.class, a.inviter());
    }

    private void overlap(String label, boolean rejected, Runnable first, Runnable second) throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var firstLocked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var contender = new AtomicLong();
        try {
            var one = pool.submit(() -> asAdmin(() -> new TransactionTemplate(tx).executeWithoutResult(state -> {
                first.run();
                firstLocked.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Gate timed out");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            })));
            if (!firstLocked.await(6, TimeUnit.SECONDS)) {
                if (one.isDone()) one.get();
                throw new AssertionError("First transaction did not reach its commit gate: " + label);
            }
            var two = pool.submit(() -> asAdmin(() -> new TransactionTemplate(tx).executeWithoutResult(state -> {
                contender.set(jdbc.queryForObject("SELECT CONNECTION_ID()", Long.class));
                second.run();
                assertThat(state.isRollbackOnly()).as(label + " rollback-only state").isEqualTo(rejected);
                if (rejected) state.setRollbackOnly();
            })));
            boolean observed = false;
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!two.isDone() && System.nanoTime() < until) {
                if (contender.get() > 0 && jdbc.queryForObject("""
                        SELECT COUNT(*) FROM performance_schema.data_lock_waits w
                        JOIN performance_schema.threads t ON t.THREAD_ID=w.REQUESTING_THREAD_ID
                        JOIN performance_schema.data_locks l ON l.ENGINE_LOCK_ID=w.REQUESTING_ENGINE_LOCK_ID
                        WHERE t.PROCESSLIST_ID=? AND l.OBJECT_SCHEMA=DATABASE() AND l.OBJECT_NAME='user'
                        """, Integer.class, contender.get()) > 0) {
                    observed = true;
                    break;
                }
                Thread.sleep(20);
            }
            release.countDown();
            one.get(12, TimeUnit.SECONDS);
            two.get(12, TimeUnit.SECONDS);
            assertThat(observed).as(label + " waits for the inviter user row").isTrue();
            System.out.println("InnoDB wait observed and both transactions finished: " + label);
        } finally {
            release.countDown();
            pool.shutdownNow();
            pool.awaitTermination(3, TimeUnit.SECONDS);
        }
    }

    private static void asAdmin(Runnable action) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Map.of("userId", 1L, "userType", "ADMIN"), null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        try {
            action.run();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static void reject(int code, String reason, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getCode()).isEqualTo(code);
            assertThat(e.getMessage()).contains(reason);
        });
    }
}
