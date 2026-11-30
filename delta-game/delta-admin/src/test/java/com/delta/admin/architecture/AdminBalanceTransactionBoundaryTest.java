package com.delta.admin.architecture;

import com.delta.admin.MySqlTestSupport;
import com.delta.admin.controller.AdminUserController;
import com.delta.admin.service.UserManagementService;
import com.delta.common.exception.BusinessException;
import com.delta.common.tenant.TenantContext;
import com.delta.order.service.OrderService;
import com.delta.pay.service.TransactionService;
import com.delta.pay.service.impl.TransactionServiceImpl;
import com.delta.user.service.UserService;
import com.delta.user.service.impl.WalletServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest(classes = AdminBalanceTransactionBoundaryTest.Config.class, properties = {
        "spring.profiles.active=test", "spring.datasource.type=com.zaxxer.hikari.HikariDataSource",
        "spring.autoconfigure.exclude=com.alibaba.druid.spring.boot3.autoconfigure.DruidDataSourceAutoConfigure"
})
class AdminBalanceTransactionBoundaryTest {
    @Configuration
    @EnableMethodSecurity
    @EnableAutoConfiguration
    @MapperScan({"com.delta.user.mapper", "com.delta.pay.mapper"})
    @Import({AdminUserController.class, WalletServiceImpl.class, TransactionServiceImpl.class})
    static class Config {}

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry p) {
        boolean mysql = MySqlTestSupport.enabled("BALANCE_TX_TEST_MYSQL");
        p.add("spring.datasource.url", () -> mysql ? MySqlTestSupport.jdbcUrl("p2b_balance_qa")
                : "jdbc:h2:mem:p2b-balance;MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=TRANSACTION");
        p.add("spring.datasource.username", () -> mysql ? MySqlTestSupport.username() : "sa");
        p.add("spring.datasource.password", () -> mysql ? MySqlTestSupport.password() : "");
        p.add("spring.datasource.driver-class-name", () -> mysql ? "com.mysql.cj.jdbc.Driver" : "org.h2.Driver");
    }

    @Autowired AdminUserController controller;
    @Autowired JdbcTemplate jdbc;
    @SpyBean TransactionService ledger;
    @MockBean UserService users;
    @MockBean OrderService orders;
    @MockBean UserManagementService management;
    private long id;

    @BeforeEach
    void account() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS wallet(id BIGINT PRIMARY KEY AUTO_INCREMENT, user_id BIGINT UNIQUE,
                balance DECIMAL(12,2), frozen_amount DECIMAL(12,2), created_at DATETIME, updated_at DATETIME)
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS `transaction`(id BIGINT PRIMARY KEY AUTO_INCREMENT, type VARCHAR(20),
                user_type VARCHAR(20), user_id BIGINT, amount DECIMAL(12,2), balance_before DECIMAL(12,2),
                balance_after DECIMAL(12,2), related_order_id BIGINT, related_payment_id BIGINT,
                related_withdraw_id BIGINT, remark VARCHAR(255), created_at DATETIME)
                """);
        id = java.util.concurrent.ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        jdbc.update("INSERT INTO wallet(user_id,balance,frozen_amount) VALUES(?,100,0)", id);
    }

    @Test @WithMockUser(roles = "CS")
    void staffWithoutAdminRoleCannotChangeTheWallet() {
        assertThatThrownBy(() -> controller.adjustBalance(id, Map.of("amount", 5)))
                .isInstanceOf(AccessDeniedException.class);
        assertWallet("100", 0);
    }

    @Test @WithMockUser(roles = "ADMIN")
    void ledgerFailureRollsBackBothWritesInTheCallingTenant() {
        doAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            assertThat(TenantContext.requireId()).isEqualTo("p2b-test");
            call.callRealMethod();
            throw new IllegalStateException("synthetic ledger failure");
        }).when(ledger).record(eq("ADMIN_DEDUCT"), eq("USER"), eq(id), any(), any(), any(),
                isNull(), isNull(), isNull(), anyString());

        try (var tenant = TenantContext.open("p2b-test")) {
            assertThatThrownBy(() -> controller.adjustBalance(id, Map.of("amount", -10)))
                    .isInstanceOf(IllegalStateException.class).hasMessage("synthetic ledger failure");
        }
        assertWallet("100", 0);
    }

    @Test
    void competingDebitsCannotConsumeTheSameBalance() throws Exception {
        var start = new CyclicBarrier(2);
        Callable<Boolean> debit = () -> {
            SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("operator", null, "ROLE_ADMIN"));
            try (var tenant = TenantContext.open("p2b-test")) {
                start.await(10, TimeUnit.SECONDS);
                controller.adjustBalance(id, Map.of("amount", -75));
                return true;
            } catch (BusinessException denied) {
                assertThat(denied.getMessage()).contains("余额不能为负数");
                return false;
            } finally {
                SecurityContextHolder.clearContext();
            }
        };
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(debit);
            var b = pool.submit(debit);
            assertThat(java.util.List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        } finally {
            pool.shutdownNow();
        }
        assertWallet("25", 1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM `transaction` WHERE user_id=? AND type='ADMIN_DEDUCT' "
                + "AND amount=75 AND balance_before=100 AND balance_after=25", Integer.class, id)).isEqualTo(1);
    }

    private void assertWallet(String expected, int entries) {
        assertThat(jdbc.queryForObject("SELECT balance FROM wallet WHERE user_id=?", BigDecimal.class, id))
                .isEqualByComparingTo(expected);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM `transaction` WHERE user_id=?", Integer.class, id))
                .isEqualTo(entries);
    }
}
