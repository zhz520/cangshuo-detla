package com.delta.admin;

import com.delta.admin.service.UserManagementService;
import com.delta.common.event.BusinessEvent;
import com.delta.common.event.OrderConfirmedEvent;
import com.delta.common.exception.BusinessException;
import com.delta.marketing.listener.InviteRewardListener;
import com.delta.marketing.listener.InviteRewardRefundListener;
import com.delta.order.service.OrderService;
import com.delta.pay.service.PaymentService;
import com.delta.pay.service.TransactionService;
import com.delta.player.service.WithdrawService;
import com.delta.player.service.impl.PlayerServiceImpl;
import com.delta.player.service.impl.PlayerWalletServiceImpl;
import com.delta.system.service.SysConfigService;
import com.delta.system.service.impl.OperationLogServiceImpl;
import com.delta.user.service.impl.UserServiceImpl;
import com.delta.user.service.impl.WalletServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.jdbc.Sql;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/** Verifies both commit orders between account closure and referral reward / refund clawback. */
@SpringBootTest(classes = AccountClosureInviteChainTest.Config.class, properties = {
        "spring.profiles.active=test",
        "spring.datasource.url=jdbc:h2:mem:closure-invite;MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER,LEVEL,TRANSACTION",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.type=com.zaxxer.hikari.HikariDataSource",
        "spring.main.allow-bean-definition-overriding=true"
})
@Sql(scripts = {"/reward-schema.sql", "/account-closure-schema.sql"}, config = @org.springframework.test.context.jdbc.SqlConfig(encoding = "UTF-8"))
class AccountClosureInviteChainTest {
    @Configuration
    @EnableAutoConfiguration(excludeName = "com.alibaba.druid.spring.boot3.autoconfigure.DruidDataSourceAutoConfigure")
    @MapperScan({"com.delta.user.mapper", "com.delta.player.mapper", "com.delta.common.mapper", "com.delta.system.mapper"})
    @Import({
            UserServiceImpl.class, WalletServiceImpl.class, PlayerServiceImpl.class, PlayerWalletServiceImpl.class,
            OperationLogServiceImpl.class, com.delta.common.mybatis.handler.MetaObjectHandlerImpl.class,
            UserManagementService.class, InviteRewardListener.class, InviteRewardRefundListener.class
    })
    static class Config {
        @org.springframework.context.annotation.Bean
        PasswordEncoder passwordEncoder() {
            return new BCryptPasswordEncoder();
        }
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired UserManagementService management;
    @Autowired InviteRewardListener rewardListener;
    @Autowired InviteRewardRefundListener refundListener;
    @MockBean OrderService orders;
    @MockBean PaymentService payments;
    @MockBean TransactionService transactions;
    @MockBean WithdrawService withdraws;
    @MockBean SysConfigService configs;

    @BeforeEach
    void setup() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        Map.of("userId", 1L, "userType", "ADMIN"),
                        null,
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        when(configs.getConfigValue("marketing.invite.enabled", "false")).thenReturn("true");
        when(configs.getConfigValue("marketing.invite.reward_amount", "10")).thenReturn("10");
        // User 8 has no orders of their own in reward-schema.sql except order 102 (REVIEWED); zero wallet so user 8 is eligible for closure.
        jdbc.update("UPDATE wallet SET balance=0, frozen_amount=0 WHERE user_id=8");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void closureBeforeConfirmCancelsPendingRelationAndNeverCreditsArchivedWallet() {
        jdbc.update("INSERT INTO invite_relation(id,inviter_id,invitee_id,code,status) VALUES(10,8,7,'INV00008','PENDING')");

        management.delete(8L);
        assertThat(jdbc.queryForObject("SELECT status FROM invite_relation WHERE id=10", String.class)).isEqualTo("CANCELLED");

        rewardListener.onConfirmed(new OrderConfirmedEvent(this, 100L, "SYSTEM"));
        assertThat(jdbc.queryForObject("SELECT balance FROM wallet WHERE user_id=8", BigDecimal.class)).isEqualByComparingTo("0.00");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM invite_reward WHERE inviter_id=8", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM `transaction` WHERE user_id=8", Integer.class)).isZero();
    }

    @Test
    void confirmBeforeClosureCreditsWalletAndBlocksClosure() {
        jdbc.update("INSERT INTO invite_relation(id,inviter_id,invitee_id,code,status) VALUES(11,8,7,'INV00008','PENDING')");

        rewardListener.onConfirmed(new OrderConfirmedEvent(this, 100L, "SYSTEM"));
        assertThat(jdbc.queryForObject("SELECT balance FROM wallet WHERE user_id=8", BigDecimal.class)).isEqualByComparingTo("10.00");

        assertThatThrownBy(() -> management.delete(8L))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(409);
                    assertThat(e.getMessage()).contains("余额");
                });
    }

    @Test
    void refundBeforeClosureCreatesPendingDebtAndBlocksClosure() {
        jdbc.update("INSERT INTO invite_relation(id,inviter_id,invitee_id,code,status) VALUES(12,8,7,'INV00008','REWARDED')");
        jdbc.update("INSERT INTO invite_reward(id,inviter_id,invitee_id,order_id,amount,status) VALUES(20,8,7,100,10.00,'PAID')");
        jdbc.update("INSERT INTO payment(order_id,amount,refund_amount,status,payment_no,user_id,biz_type,pay_method) VALUES(100,50.00,50.00,'REFUNDED','P100',7,'ORDER','BALANCE')");

        refundListener.onOrderRefunded(new BusinessEvent(this, "ORDER_REFUNDED", "USER", 7L, 100L, "全额退款"));
        assertThat(jdbc.queryForObject("SELECT status FROM invite_reward_debt WHERE reward_id=20", String.class)).isEqualTo("PENDING");

        assertThatThrownBy(() -> management.delete(8L))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(409);
                    assertThat(e.getMessage()).contains("邀请返利欠款");
                });
    }

    @Test
    void inFlightRefundOnRewardedInviteeOrderBlocksInviterClosure() {
        jdbc.update("INSERT INTO invite_relation(id,inviter_id,invitee_id,code,status) VALUES(13,8,7,'INV00008','REWARDED')");
        jdbc.update("INSERT INTO invite_reward(id,inviter_id,invitee_id,order_id,amount,status) VALUES(21,8,7,100,10.00,'PAID')");
        jdbc.update("INSERT INTO refund_request(order_id,status) VALUES(100,'ADMIN_APPROVED')");

        assertThatThrownBy(() -> management.delete(8L))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(409);
                    assertThat(e.getMessage()).contains("退款或投诉");
                });
    }

    @Test
    void closureBeforePostSettlementRefundWritesOffCancelledDebtAndKeepsArchivedWalletZero() {
        jdbc.update("INSERT INTO invite_relation(id,inviter_id,invitee_id,code,status) VALUES(14,8,7,'INV00008','REWARDED')");
        jdbc.update("INSERT INTO invite_reward(id,inviter_id,invitee_id,order_id,amount,status) VALUES(22,8,7,100,10.00,'PAID')");

        management.delete(8L);
        assertThat(jdbc.queryForObject("SELECT deleted FROM `user` WHERE id=8", Integer.class)).isEqualTo(1);

        jdbc.update("INSERT INTO payment(order_id,amount,refund_amount,status,payment_no,user_id,biz_type,pay_method) VALUES(100,50.00,50.00,'REFUNDED','P100',7,'ORDER','BALANCE')");
        refundListener.onOrderRefunded(new BusinessEvent(this, "ORDER_REFUNDED", "USER", 7L, 100L, "事后全额退款"));

        assertThat(jdbc.queryForObject("SELECT balance FROM wallet WHERE user_id=8", BigDecimal.class)).isEqualByComparingTo("0.00");
        assertThat(jdbc.queryForObject("SELECT status FROM invite_reward WHERE id=22", String.class)).isEqualTo("REVOKED");
        assertThat(jdbc.queryForObject("SELECT status FROM invite_relation WHERE id=14", String.class)).isEqualTo("REFUNDED");
        assertThat(jdbc.queryForObject("SELECT status FROM invite_reward_debt WHERE reward_id=22", String.class)).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT recovered_at FROM invite_reward_debt WHERE reward_id=22", Object.class)).isNotNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM `transaction` WHERE user_id=8", Integer.class)).isZero();
    }
}
