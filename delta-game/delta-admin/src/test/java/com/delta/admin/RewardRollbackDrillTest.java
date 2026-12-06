package com.delta.admin;

import com.delta.common.event.BusinessEvent;
import com.delta.common.membership.CustomerMembershipQuery;
import com.delta.finance.service.SettlementRecoveryService;
import com.delta.pay.config.WxPayConfiguration;
import com.delta.pay.entity.Payment;
import com.delta.pay.service.PaymentService;
import com.delta.pay.service.WechatPayScene;
import com.delta.pay.service.impl.PaymentServiceImpl;
import com.delta.pay.service.impl.TransactionServiceImpl;
import com.wechat.pay.java.core.notification.NotificationParser;
import com.wechat.pay.java.core.notification.RequestParam;
import com.wechat.pay.java.service.payments.jsapi.JsapiServiceExtension;
import com.wechat.pay.java.service.payments.jsapi.model.QueryOrderByOutTradeNoRequest;
import com.wechat.pay.java.service.payments.model.Transaction;
import com.wechat.pay.java.service.payments.model.TransactionAmount;
import com.wechat.pay.java.service.refund.model.Amount;
import com.wechat.pay.java.service.refund.model.Refund;
import com.wechat.pay.java.service.refund.model.RefundNotification;
import com.wechat.pay.java.service.refund.model.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import java.lang.reflect.Method;
import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Two runs against the same disposable MySQL schema, with no fixture reset in the rollback run. */
@EnabledIfEnvironmentVariable(named="REWARD_ROLLBACK_PHASE", matches="write|verify")
@RecordApplicationEvents
@SpringBootTest(classes=RewardRollbackDrillTest.Config.class, properties="spring.main.allow-bean-definition-overriding=true")
class RewardRollbackDrillTest extends RewardGrabIntegrationTest {
    private static final String APP = "rollback-fixture-app";
    private static final String MERCHANT = "rollback-fixture-merchant";
    private static final BigDecimal TEN = new BigDecimal("10.00");

    @Configuration
    @Import({RewardGrabIntegrationTest.Config.class, SettlementRecoveryService.class})
    @ComponentScan(basePackageClasses=PaymentServiceImpl.class,
            excludeFilters=@ComponentScan.Filter(type=FilterType.ASSIGNABLE_TYPE, classes=TransactionServiceImpl.class))
    static class Config {}

    @Autowired PaymentService payments;
    @Autowired CustomerMembershipQuery membership;
    @Autowired SettlementRecoveryService settlement;
    @Autowired ApplicationEvents events;
    @MockBean WxPayConfiguration wx;

    private NotificationParser parser;
    private JsapiServiceExtension query;

    private boolean writing() { return "write".equals(System.getenv("REWARD_ROLLBACK_PHASE")); }

    @BeforeEach
    @Override void resetGrabFixture() throws Exception {
        assertThat(System.getenv("TEST_MYSQL_HOST")).isEqualTo("127.0.0.1");
        assertThat(System.getenv("ORDER_GRAB_REFUND_TEST_MYSQL")).isEqualTo("1");
        assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).isEqualTo("order_grab_refund_qa");
        assertThat(jdbc.queryForObject("SELECT @@version", String.class)).startsWith("8.4.");
        if (writing()) {
            super.resetGrabFixture();
            jdbc.execute("""
                ALTER TABLE payment ADD id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                ADD COLUMN recharge_bonus DECIMAL(12,2), ADD COLUMN wx_app_id VARCHAR(64),
                ADD COLUMN wx_transaction_id VARCHAR(64), ADD COLUMN wx_prepay_id VARCHAR(64),
                ADD COLUMN refund_no VARCHAR(64), ADD COLUMN refund_time DATETIME,
                ADD COLUMN created_at DATETIME, ADD COLUMN updated_at DATETIME
                """);
            jdbc.update("INSERT INTO payment(order_id,user_id,biz_type,amount,status,payment_no,pay_method,paid_at) VALUES " +
                    "(100,7,'ORDER',50,'PAID','ORIGINAL-100','BALANCE',CURRENT_TIMESTAMP)," +
                    "(101,7,'ORDER',50,'PAID','ORIGINAL-101','BALANCE',CURRENT_TIMESTAMP)");
            jdbc.update("UPDATE sys_config SET config_value=REPLACE(config_value,'{','{\"paymentMethods\":[\"WECHAT\"],') WHERE config_key='features.reward_grab'");
            jdbc.update("UPDATE " + orderTable() + " SET settled=1 WHERE id=101");
        }
        var clients = mock(WxPayConfiguration.CachedClients.class);
        parser = mock(NotificationParser.class);
        query = mock(JsapiServiceExtension.class);
        when(clients.getConfig()).thenReturn(new WxPayConfiguration.RuntimeConfig(true, APP, MERCHANT,
                null,null,null,null,null,null,null,null));
        when(clients.getNotificationParser()).thenReturn(parser);
        when(clients.getJsapiService()).thenReturn(query);
        when(wx.getClients()).thenReturn(clients);
    }

    @Test void survivesArtifactSwitchWithoutResettingPaymentOrWalletRows() throws Exception {
        if (writing()) {
            Payment paid = prepare(100L);
            Payment refunding = prepare(101L);
            notifyPaid(paid, "fixture-transaction-1");
            notifyPaid(refunding, "fixture-transaction-2");
            long rewardId = jdbc.queryForObject("SELECT id FROM player_reward WHERE order_id=101", Long.class);
            var context = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
            context.setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                    java.util.Map.of("userId", 1L, "userType", "ADMIN"), null,
                    java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ADMIN"))));
            org.springframework.security.core.context.SecurityContextHolder.setContext(context);
            try {
                rewards.reverse(rewardId, 1L, "rollback drill");
            } finally {
                org.springframework.security.core.context.SecurityContextHolder.clearContext();
            }
            prepare(100L); // Leave a third prepay in flight to exercise post-rollback channel query.
            assertThat(events.stream(BusinessEvent.class).map(BusinessEvent::getEventType).toList()).contains("打赏到账");
        } else {
            assertThatThrownBy(this::creationMethod).isInstanceOf(NoSuchMethodException.class);
        }
        assertThat(state("payment", "order_id=100 AND biz_type='PLAYER_REWARD' AND status='PAID'")).isEqualTo("PAID");
        assertThat(state("payment", "order_id=101 AND biz_type='PLAYER_REWARD'")).isEqualTo("REFUNDING");
        assertThat(state("player_reward", "order_id=101")).isEqualTo("REVERSAL_REFUNDING");
        assertBalancesAndOriginalOrders();

        if (!writing()) {
            var outgoing = payments.getOne(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<Payment>()
                    .eq(Payment::getBizType, "PLAYER_REWARD").eq(Payment::getOrderId, 101L));
            var pending = payments.getOne(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<Payment>()
                    .eq(Payment::getBizType, "PLAYER_REWARD").eq(Payment::getStatus, "PAYING"));
            when(query.queryOrderByOutTradeNo(any(QueryOrderByOutTradeNoRequest.class)))
                    .thenReturn(success(pending, "fixture-transaction-3"));
            payments.reconcilePayment(pending.getId());
            assertThat(payments.getById(pending.getId()).getStatus()).isEqualTo("REFUNDING");
            var failed = new RefundNotification();
            failed.setOutTradeNo(outgoing.getPaymentNo());
            failed.setOutRefundNo(outgoing.getRefundNo());
            failed.setTransactionId(outgoing.getWxTransactionId());
            failed.setAmount(refundAmount());
            failed.setRefundStatus(Status.ABNORMAL);
            when(parser.parse(any(RequestParam.class), eq(RefundNotification.class))).thenReturn(failed);
            payments.handleWxRefundV3Notify("fixture", "serial", "nonce", "1", "signature");
            assertThat(state("player_reward", "order_id=101")).isEqualTo("REVERSAL_REFUND_FAILED");
            var confirmed = new Refund();
            confirmed.setOutTradeNo(outgoing.getPaymentNo());
            confirmed.setOutRefundNo(outgoing.getRefundNo());
            confirmed.setTransactionId(outgoing.getWxTransactionId());
            confirmed.setAmount(refundAmount());
            confirmed.setStatus(Status.SUCCESS);
            payments.acceptRefundResult(confirmed);
            payments.acceptRefundResult(confirmed);
            assertThat(state("player_reward", "order_id=101")).isEqualTo("REVERSED");
            assertThat(state("player_reward", "order_id=100")).isEqualTo("PAID");
            // A settlement reconciliation triggered for the original order must ignore the reward refund.
            settlement.refunded(new BusinessEvent(this, "ORDER_REFUNDED", "USER", 7L, 101L, "fixture"));
            assertBalancesAndOriginalOrders();
            var eventTypes = events.stream(BusinessEvent.class).map(BusinessEvent::getEventType).toList();
            assertThat(eventTypes).doesNotContain("ORDER_REFUNDED", "ORDER_REFUND_FAILED", "打赏到账");
            assertThat(eventTypes.stream().filter("打赏冲正"::equals)).hasSize(2);
        }
        System.out.println("reward rollback " + System.getenv("REWARD_ROLLBACK_PHASE") +
                ": persisted MySQL payments, wallet 100.00/30.00, order statuses unchanged, member spend 100.00");
    }

    private void assertBalancesAndOriginalOrders() {
        assertThat(state(orderTable(), "id=100")).isEqualTo("CONFIRMED");
        assertThat(state(orderTable(), "id=101")).isEqualTo("COMPLETED");
        assertThat(state("payment", "payment_no='ORIGINAL-100'")).isEqualTo("PAID");
        assertThat(state("payment", "payment_no='ORIGINAL-101'")).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT balance FROM wallet WHERE user_id=7", BigDecimal.class)).isEqualByComparingTo("100");
        assertThat(jdbc.queryForObject("SELECT balance FROM player_wallet WHERE player_id=1", BigDecimal.class)).isEqualByComparingTo("30");
        assertThat(membership.account(7L).netSpend()).isEqualByComparingTo("100");
    }

    private String orderTable() { return Character.toString(96) + "order" + Character.toString(96); }

    private String state(String table, String fixturePredicate) {
        return jdbc.queryForObject("SELECT status FROM " + table + " WHERE " + fixturePredicate, String.class);
    }

    private Method creationMethod() throws NoSuchMethodException {
        return PaymentService.class.getMethod("createPlayerRewardPayment",
                Long.class, Long.class, BigDecimal.class, WechatPayScene.class, String.class);
    }

    private Payment prepare(long order) throws Exception {
        return (Payment) creationMethod().invoke(payments, order, 7L, TEN, WechatPayScene.H5, APP);
    }

    private void notifyPaid(Payment payment, String transactionId) {
        when(parser.parse(any(RequestParam.class), eq(Transaction.class))).thenReturn(success(payment, transactionId));
        payments.handleWxPayV3Notify("fixture", "serial", "nonce", "1", "signature");
    }

    private Transaction success(Payment payment, String transactionId) {
        Transaction result = new Transaction();
        result.setOutTradeNo(payment.getPaymentNo());
        result.setTransactionId(transactionId);
        result.setTradeState(Transaction.TradeStateEnum.SUCCESS);
        result.setAppid(APP);
        result.setMchid(MERCHANT);
        var amount = new TransactionAmount();
        amount.setCurrency("CNY");
        amount.setTotal(1000);
        result.setAmount(amount);
        return result;
    }

    private Amount refundAmount() {
        var amount = new Amount();
        amount.setCurrency("CNY");
        amount.setTotal(1000L);
        amount.setRefund(1000L);
        return amount;
    }
}
