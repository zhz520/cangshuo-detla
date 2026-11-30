package com.delta.pay.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.delta.order.entity.Order;
import com.delta.order.service.OrderProgressService;
import com.delta.order.service.OrderService;
import com.delta.pay.mapper.PaymentMapper;
import com.delta.pay.mapper.TransactionMapper;
import com.delta.pay.service.PaymentService;
import com.delta.user.mapper.WalletMapper;
import com.delta.user.service.impl.WalletServiceImpl;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import static org.mockito.Mockito.*;

/** Minimal real payment/ledger persistence for the dedicated refund workflow fixture. No external clients. */
public final class RefundPostingFixture {
    private RefundPostingFixture() {}

    public static PaymentService balance(JdbcTemplate jdbc, ApplicationEventPublisher events) throws Exception {
        jdbc.execute("DROP TABLE IF EXISTS wallet");
        jdbc.execute("DROP TABLE IF EXISTS `transaction`");
        jdbc.execute("CREATE TABLE wallet(id BIGINT PRIMARY KEY,user_id BIGINT,balance DECIMAL(12,2),frozen_amount DECIMAL(12,2)," +
                "created_at TIMESTAMP NULL,updated_at TIMESTAMP NULL)");
        jdbc.update("INSERT INTO wallet(id,user_id,balance,frozen_amount) VALUES(1,7,5,0)");
        jdbc.execute("CREATE TABLE `transaction`(id BIGINT AUTO_INCREMENT PRIMARY KEY,type VARCHAR(32),user_type VARCHAR(16)," +
                "user_id BIGINT,amount DECIMAL(12,2),balance_before DECIMAL(12,2),balance_after DECIMAL(12,2),related_order_id BIGINT," +
                "related_payment_id BIGINT,related_withdraw_id BIGINT,remark VARCHAR(255),created_at TIMESTAMP NULL)");
        for (String column : new String[]{"payment_no VARCHAR(64)", "recharge_bonus DECIMAL(12,2)", "wx_app_id VARCHAR(64)",
                "wx_transaction_id VARCHAR(64)", "wx_prepay_id VARCHAR(64)", "paid_at TIMESTAMP NULL","created_at TIMESTAMP NULL"})
            jdbc.execute("ALTER TABLE payment ADD " + column);
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(jdbc.getDataSource());
        factory.setConfiguration(config);
        var sessions = factory.getObject();
        for (Class<?> mapper : new Class<?>[]{PaymentMapper.class, WalletMapper.class, TransactionMapper.class})
            sessions.getConfiguration().addMapper(mapper);
        var template = new SqlSessionTemplate(sessions);
        var wallets = new WalletServiceImpl();
        ReflectionTestUtils.setField(wallets, "baseMapper", template.getMapper(WalletMapper.class));
        var ledger = new TransactionServiceImpl();
        ReflectionTestUtils.setField(ledger, "baseMapper", template.getMapper(TransactionMapper.class));
        var orders = mock(OrderService.class);
        when(orders.getById(100L)).thenAnswer(inv -> {
            Order o = new Order();
            o.setId(100L); o.setUserId(7L);
            o.setStatus(jdbc.queryForObject("SELECT status FROM `order` WHERE id=100 FOR UPDATE", String.class));
            return o;
        });
        when(orders.updateById(any(Order.class))).thenAnswer(inv ->
                jdbc.update("UPDATE `order` SET status=? WHERE id=100", inv.<Order>getArgument(0).getStatus()) == 1);
        var accounts = new PaymentAccounts(jdbc, null, orders);
        var posting = new OrderPaymentPosting(ledger, orders, mock(OrderProgressService.class), wallets, null, null, events, accounts);
        var refunds = new PaymentRefunds(jdbc, orders, wallets, ledger, events, accounts, posting);
        var payments = new PaymentServiceImpl(null, null, null, refunds, accounts, posting);
        ReflectionTestUtils.setField(payments, "baseMapper", template.getMapper(PaymentMapper.class));
        return payments;
    }
}
