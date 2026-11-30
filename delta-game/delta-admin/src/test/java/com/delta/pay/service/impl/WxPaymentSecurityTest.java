package com.delta.pay.service.impl;

import com.delta.admin.MySqlTestSupport;
import com.delta.common.exception.BusinessException;
import com.delta.order.service.OrderProgressService;
import com.delta.order.service.OrderService;
import com.delta.pay.config.WxPayConfiguration;
import com.delta.pay.entity.Payment;
import com.delta.pay.mapper.PaymentMapper;
import com.delta.pay.service.PaymentService;
import com.delta.pay.service.TransactionService;
import com.delta.product.service.ProductService;
import com.delta.system.service.SysConfigService;
import com.delta.user.entity.Wallet;
import com.delta.user.service.WalletService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wechat.pay.java.core.RSAPublicKeyConfig;
import com.wechat.pay.java.core.notification.NotificationParser;
import com.wechat.pay.java.service.payments.jsapi.JsapiServiceExtension;
import com.wechat.pay.java.service.payments.jsapi.model.QueryOrderByOutTradeNoRequest;
import com.wechat.pay.java.service.payments.model.Transaction;
import com.wechat.pay.java.service.payments.model.TransactionAmount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.Signature;
import java.sql.Connection;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Public service through Spring's transaction proxy and the real SDK parser. All keys exist only in memory. */
@SpringBootTest(classes = WxPaymentSecurityTest.Config.class, webEnvironment = SpringBootTest.WebEnvironment.NONE)
class WxPaymentSecurityTest {
    @Configuration
    @EnableAutoConfiguration(excludeName = "com.alibaba.druid.spring.boot3.autoconfigure.DruidDataSourceAutoConfigure")
    @MapperScan(basePackageClasses = PaymentMapper.class)
    @ComponentScan(basePackageClasses = PaymentServiceImpl.class,
            excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = TransactionServiceImpl.class))
    static class Config {}

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry props) {
        boolean mysql = MySqlTestSupport.enabled("WXPAY_SPLIT_TEST_MYSQL");
        props.add("spring.datasource.url", () -> mysql ? MySqlTestSupport.jdbcUrl("wxpay_split_qa")
                : "jdbc:h2:mem:wxpay_split_qa;MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER");
        props.add("spring.datasource.username", () -> mysql ? MySqlTestSupport.username() : "sa");
        props.add("spring.datasource.password", () -> mysql ? MySqlTestSupport.password() : "");
        props.add("spring.datasource.driver-class-name", () -> mysql ? "com.mysql.cj.jdbc.Driver" : "org.h2.Driver");
        props.add("spring.datasource.type", () -> "com.zaxxer.hikari.HikariDataSource");
    }

    @Autowired PaymentService payments;
    @Autowired JdbcTemplate jdbc;
    @MockBean TransactionService transactions;
    @MockBean OrderService orders;
    @MockBean OrderProgressService progress;
    @MockBean ProductService products;
    @MockBean WalletService wallets;
    @MockBean SysConfigService configs;
    @MockBean WxPayConfiguration wx;
    @MockBean StringRedisTemplate redis;

    private static final AtomicLong IDS = new AtomicLong(100);
    private static final String APP = "fixture-app", MERCHANT = "fixture-merchant", SERIAL = "PUB_KEY_ID_FIXTURE";
    private static final ObjectMapper JSON = new ObjectMapper();
    private final long user = IDS.incrementAndGet();
    private final String number = UUID.randomUUID().toString(), tx = UUID.randomUUID().toString();
    private final String aes = UUID.randomUUID().toString().replace("-", "");
    private KeyPair platform;
    private JsapiServiceExtension jsapi;
    private long id;

    @BeforeEach void fixture() throws Exception {
        assertThat(AopUtils.isAopProxy(payments)).isTrue();
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        platform = generator.generateKeyPair();
        var config = new RSAPublicKeyConfig.Builder().merchantId(MERCHANT).merchantSerialNumber("fixture-serial")
                .privateKey(generator.generateKeyPair().getPrivate()).publicKey(platform.getPublic())
                .publicKeyId(SERIAL).apiV3Key(aes).build();
        var clients = mock(WxPayConfiguration.CachedClients.class);
        when(clients.getConfig()).thenReturn(new WxPayConfiguration.RuntimeConfig(true, APP, MERCHANT,
                null, null, null, null, null, null, null, null));
        when(clients.getNotificationParser()).thenReturn(new NotificationParser(config));
        jsapi = mock(JsapiServiceExtension.class);
        when(clients.getJsapiService()).thenReturn(jsapi);
        when(wx.getClients()).thenReturn(clients);
        jdbc.execute("CREATE TABLE IF NOT EXISTS payment(id BIGINT AUTO_INCREMENT PRIMARY KEY,payment_no VARCHAR(64) UNIQUE,"
                + "order_id BIGINT,user_id BIGINT,biz_type VARCHAR(32),amount DECIMAL(12,2),recharge_bonus DECIMAL(12,2),"
                + "pay_method VARCHAR(32),wx_app_id VARCHAR(64),status VARCHAR(32),wx_transaction_id VARCHAR(64),"
                + "wx_prepay_id VARCHAR(64),refund_amount DECIMAL(12,2),refund_no VARCHAR(64),refund_reason VARCHAR(128),"
                + "refund_time TIMESTAMP NULL,paid_at TIMESTAMP NULL,created_at TIMESTAMP NULL,updated_at TIMESTAMP NULL)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS `user`(id BIGINT PRIMARY KEY,deleted INT)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS fixture_wallet(id BIGINT PRIMARY KEY,balance DECIMAL(12,2))");
        jdbc.execute("CREATE TABLE IF NOT EXISTS fixture_ledger(user_id BIGINT,amount DECIMAL(12,2))");
        jdbc.update("INSERT INTO `user`(id,deleted) VALUES(?,0)", user);
        jdbc.update("INSERT INTO fixture_wallet VALUES(?,0)", user);
        jdbc.update("INSERT INTO payment(payment_no,user_id,biz_type,amount,recharge_bonus,pay_method,wx_app_id,status)"
                + " VALUES(?,?,'RECHARGE',10,2,'WECHAT_MINIAPP',?,'PAYING')", number, user, APP);
        id = jdbc.queryForObject("SELECT id FROM payment WHERE payment_no=?", Long.class, number);
        when(wallets.getByUserId(user)).thenAnswer(i -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            assertThat(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()).isEqualTo(Connection.TRANSACTION_READ_COMMITTED);
            var wallet = new Wallet();
            wallet.setBalance(jdbc.queryForObject("SELECT balance FROM fixture_wallet WHERE id=? FOR UPDATE", BigDecimal.class, user));
            return wallet;
        });
        when(wallets.updateById(any(Wallet.class))).thenAnswer(i -> jdbc.update(
                "UPDATE fixture_wallet SET balance=? WHERE id=?", ((Wallet)i.getArgument(0)).getBalance(), user) == 1);
        doAnswer(i -> { jdbc.update("INSERT INTO fixture_ledger VALUES(?,?)", user, (BigDecimal)i.getArgument(3)); return null; })
                .when(transactions).record(eq("RECHARGE"), eq("USER"), eq(user), any(), any(), any(), isNull(), eq(id), isNull(), anyString());
    }

    @Test void unsignedChangesOrWrongCertificateNeverPost() throws Exception {
        var n = notification(success(), false);
        assertThatThrownBy(() -> payments.handleWxPayV3Notify(n.body + " ", SERIAL, n.nonce, n.time, n.signature))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> payments.handleWxPayV3Notify(n.body, "PUB_KEY_ID_OTHER", n.nonce, n.time, n.signature))
                .isInstanceOf(BusinessException.class);
        assertLedger("PAYING", "0", 0);
    }

    @ParameterizedTest @ValueSource(strings = {"appid", "mchid", "total", "currency", "transaction_id", "out_trade_no"})
    void authenticatedButMismatchedNotificationCannotPost(String field) throws Exception {
        var fields = success();
        switch (field) {
            case "total" -> fields.put("amount", Map.of("total", 999, "currency", "CNY"));
            case "currency" -> fields.put("amount", Map.of("total", 1000, "currency", "USD"));
            case "transaction_id" -> fields.put(field, "");
            default -> fields.put(field, "not-the-local-value");
        }
        var n = notification(fields, false);
        assertThatThrownBy(() -> notifyPay(n)).isInstanceOf(BusinessException.class);
        assertLedger("PAYING", "0", 0);
    }

    @Test void concurrentSignedReplaysCreditOnceAndConflictingReplayIsRejected() throws Exception {
        var n = notification(success(), false);
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            java.util.concurrent.Callable<Void> notify = () -> { start.await(); notifyPay(n); return null; };
            var first = pool.submit(notify);
            var second = pool.submit(notify);
            start.countDown();
            first.get(15, TimeUnit.SECONDS);
            second.get(15, TimeUnit.SECONDS);
        } finally { pool.shutdownNow(); }
        var conflict = success();
        conflict.put("transaction_id", "different-transaction");
        var replay = notification(conflict, false);
        assertThatThrownBy(() -> notifyPay(replay)).isInstanceOf(BusinessException.class);
        assertLedger("PAID", "12", 1);
    }

    @Test void failedPostingRollsBackWalletAndPaymentTogether() throws Exception {
        doThrow(new IllegalStateException("fixture posting failure")).when(transactions)
                .record(eq("RECHARGE"), eq("USER"), eq(user), any(), any(), any(), isNull(), eq(id), isNull(), anyString());
        var n = notification(success(), false);
        assertThatThrownBy(() -> notifyPay(n)).isInstanceOf(BusinessException.class);
        assertLedger("PAYING", "0", 0);
    }

    @Test void queryCompensationUsesSameMerchantChecksAndDoesNotDoubleCredit() throws Exception {
        var remote = new Transaction();
        remote.setTradeState(Transaction.TradeStateEnum.SUCCESS); remote.setOutTradeNo(number);
        remote.setTransactionId(tx); remote.setAppid(APP); remote.setMchid("other-merchant");
        var amount = new TransactionAmount(); amount.setTotal(1000); amount.setCurrency("CNY"); remote.setAmount(amount);
        when(jsapi.queryOrderByOutTradeNo(any())).thenAnswer(i -> {
            QueryOrderByOutTradeNoRequest q = i.getArgument(0);
            assertThat(q.getMchid()).isEqualTo(MERCHANT);
            assertThat(q.getOutTradeNo()).isEqualTo(number);
            return remote;
        });
        assertThatThrownBy(() -> payments.reconcilePayment(id, false)).isInstanceOf(BusinessException.class);
        assertLedger("PAYING", "0", 0);
        remote.setMchid(MERCHANT);
        payments.reconcilePayment(id);
        notifyPay(notification(success(), false));
        assertLedger("PAID", "12", 1);
    }

    @Test void signedRefundValidatesAmountBeforeFinalizationAndBeforeReplay() throws Exception {
        jdbc.update("UPDATE payment SET status='REFUNDING',wx_transaction_id=?,refund_no=?,refund_amount=4 WHERE id=?", tx, number, id);
        Map<String,Object> result = new HashMap<>(Map.of("out_trade_no", number, "out_refund_no", number,
                "transaction_id", tx, "refund_status", "SUCCESS", "amount", Map.of("total", 1000, "refund", 400)));
        var n = notification(result, true);
        assertThatThrownBy(() -> payments.handleWxRefundV3Notify(n.body + " ", SERIAL, n.nonce, n.time, n.signature))
                .isInstanceOf(RuntimeException.class);
        assertLedger("REFUNDING", "0", 0);
        payments.handleWxRefundV3Notify(n.body, SERIAL, n.nonce, n.time, n.signature);
        payments.handleWxRefundV3Notify(n.body, SERIAL, n.nonce, n.time, n.signature);
        assertLedger("REFUNDED", "0", 0);
        result.put("amount", Map.of("total", 1000, "refund", 399, "currency", "CNY"));
        var wrong = notification(result, true);
        assertThatThrownBy(() -> payments.handleWxRefundV3Notify(wrong.body, SERIAL, wrong.nonce, wrong.time, wrong.signature))
                .isInstanceOf(BusinessException.class);
        assertLedger("REFUNDED", "0", 0);
    }

    @Test void approvalIsReadFromLockedRequestAndRepeatedInitiationKeepsTheRefundNumber() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS refund_request(id BIGINT PRIMARY KEY,order_id BIGINT,payment_id BIGINT,"
                + "amount DECIMAL(12,2),reason VARCHAR(64),status VARCHAR(24),admin_id BIGINT,admin_decision VARCHAR(24))");
        jdbc.update("UPDATE payment SET order_id=?,biz_type='ORDER',status='PAID',wx_transaction_id=? WHERE id=?", user, tx, id);
        jdbc.update("INSERT INTO refund_request VALUES(?,?,?,4,'fixture','PROCESSING',NULL,NULL)", id, user, id);
        assertThatThrownBy(() -> payments.executeApprovedRefund(id)).isInstanceOf(BusinessException.class);
        assertLedger("PAID", "0", 0);
        jdbc.update("UPDATE refund_request SET admin_id=1,admin_decision='APPROVED' WHERE id=?", id);
        payments.executeApprovedRefund(id);
        Payment pending = payments.getById(id);
        assertThat(pending.getStatus()).isEqualTo("REFUNDING");
        assertThat(pending.getRefundAmount()).isEqualByComparingTo("4");
        assertThat(pending.getRefundNo()).isNotBlank();
        payments.executeApprovedRefund(id);
        jdbc.update("UPDATE refund_request SET amount=3 WHERE id=?", id);
        assertThatThrownBy(() -> payments.executeApprovedRefund(id)).isInstanceOf(BusinessException.class);
        assertThat(payments.getById(id).getRefundNo()).isEqualTo(pending.getRefundNo());
        verify(wx, never()).getClients(); // the request is a durable outbox; no channel call inside this transaction
    }

    @Test void orderMismatchCannotPostAndLateSuccessOnlyCreatesOneRefund() throws Exception {
        jdbc.update("UPDATE payment SET order_id=?,biz_type='ORDER' WHERE id=?", user, id);
        var order = new com.delta.order.entity.Order();
        order.setId(user); order.setUserId(user); order.setStatus("PENDING_PAYMENT");
        order.setAmount(new BigDecimal("9.99"));
        when(orders.getById(user)).thenReturn(order);
        var n = notification(success(), false);
        assertThatThrownBy(() -> notifyPay(n)).isInstanceOf(BusinessException.class);
        assertLedger("PAYING", "0", 0);
        order.setAmount(new BigDecimal("10"));
        order.setPayDeadline(java.time.LocalDateTime.now().minusMinutes(5));
        notifyPay(n);
        Payment pending = payments.getById(id);
        assertThat(pending.getStatus()).isEqualTo("REFUNDING");
        assertThat(pending.getRefundAmount()).isEqualByComparingTo("10");
        assertThat(pending.getRefundNo()).isNotBlank();
        assertThatThrownBy(() -> notifyPay(n)).isInstanceOf(BusinessException.class);
        assertThat(payments.getById(id).getRefundNo()).isEqualTo(pending.getRefundNo());
        verify(orders, never()).updateById(any(com.delta.order.entity.Order.class));
    }

    @Test void depositRefundRejectsForeignOrPartialRequestsAndAcceptsLateChannelSuccess() throws Exception {
        jdbc.execute("CREATE TABLE IF NOT EXISTS player_deposit_refund(id BIGINT AUTO_INCREMENT PRIMARY KEY,payment_id BIGINT UNIQUE,player_id BIGINT,"
                + "active_payment_id BIGINT,channel_refund_no VARCHAR(64),status VARCHAR(32),last_error VARCHAR(200),"
                + "completed_at TIMESTAMP NULL,updated_at TIMESTAMP NULL)");
        jdbc.update("INSERT INTO player_deposit_refund(payment_id,player_id,active_payment_id,status) VALUES(?,?,?,'PENDING')", id,user,id);
        jdbc.update("UPDATE payment SET biz_type='PLAYER_DEPOSIT',status='PAID',wx_transaction_id=? WHERE id=?", tx,id);
        BigDecimal full = BigDecimal.TEN;
        assertThatThrownBy(() -> payments.refundPlayerDeposit(id,user + 1,full,"fixture")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> payments.refundPlayerDeposit(id,user,BigDecimal.ONE,"fixture")).isInstanceOf(BusinessException.class);
        payments.refundPlayerDeposit(id,user,full,"fixture");
        String refundNo = payments.getById(id).getRefundNo();
        payments.refundPlayerDeposit(id,user,full,"fixture");
        assertThat(payments.getById(id).getRefundNo()).isEqualTo(refundNo);
        var result = new HashMap<String,Object>(Map.of("out_trade_no",number,"out_refund_no",refundNo,
                "transaction_id",tx,"refund_status","CLOSED","amount",Map.of("total",1000,"refund",1000,"currency","CNY")));
        var closed = notification(result, true);
        payments.handleWxRefundV3Notify(closed.body,SERIAL,closed.nonce,closed.time,closed.signature);
        assertThat(payments.getById(id).getStatus()).isEqualTo("REFUND_FAILED");
        assertThat(jdbc.queryForObject("SELECT last_error FROM player_deposit_refund WHERE payment_id=?",String.class,id))
                .isEqualTo(PaymentService.DEPOSIT_REFUND_CLOSED);
        result.put("refund_status","SUCCESS");
        var completed = notification(result,true);
        payments.handleWxRefundV3Notify(completed.body,SERIAL,completed.nonce,completed.time,completed.signature);
        notifyPay(notification(success(),false)); // a paid deposit replay must not resurrect a refunded receipt
        assertLedger("REFUNDED","0",0);
        assertThat(jdbc.queryForObject("SELECT status FROM player_deposit_refund WHERE payment_id=?",String.class,id))
                .isEqualTo("REFUNDED");
        assertThat(jdbc.queryForObject("SELECT active_payment_id FROM player_deposit_refund WHERE payment_id=?",Long.class,id)).isNull();
    }

    private Map<String,Object> success() {
        return new HashMap<>(Map.of("trade_state","SUCCESS","out_trade_no",number,"transaction_id",tx,
                "appid",APP,"mchid",MERCHANT,"amount", Map.of("total",1000,"currency","CNY")));
    }
    private void assertLedger(String status, String balance, int entries) {
        assertThat(payments.getById(id).getStatus()).isEqualTo(status);
        assertThat(jdbc.queryForObject("SELECT balance FROM fixture_wallet WHERE id=?", BigDecimal.class, user)).isEqualByComparingTo(balance);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM fixture_ledger WHERE user_id=?", Integer.class, user)).isEqualTo(entries);
    }

    private record Notice(String body, String nonce, String time, String signature) {}
    private void notifyPay(Notice n) { payments.handleWxPayV3Notify(n.body, SERIAL, n.nonce, n.time, n.signature); }

    private Notice notification(Map<String,Object> plaintext, boolean refund) throws Exception {
        byte[] iv = new byte[9]; new SecureRandom().nextBytes(iv);
        String nonce = Base64.getEncoder().encodeToString(iv);
        String type = refund ? "refund" : "transaction";
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(aes.getBytes(UTF_8), "AES"),
                new GCMParameterSpec(128, nonce.getBytes(UTF_8)));
        cipher.updateAAD(type.getBytes(UTF_8));
        String ciphertext = Base64.getEncoder().encodeToString(cipher.doFinal(JSON.writeValueAsBytes(plaintext)));
        String body = JSON.writeValueAsString(Map.of("id", UUID.randomUUID().toString(), "resource_type","encrypt-resource",
                "event_type", refund ? "REFUND.SUCCESS" : "TRANSACTION.SUCCESS", "resource",Map.of(
                        "algorithm","AEAD_AES_256_GCM","nonce",nonce,"associated_data",type,"ciphertext",ciphertext)));
        String time = Long.toString(Instant.now().getEpochSecond());
        var signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(platform.getPrivate());
        signature.update((time + "\n" + nonce + "\n" + body + "\n").getBytes(UTF_8));
        return new Notice(body, nonce, time, Base64.getEncoder().encodeToString(signature.sign()));
    }
}
