package com.delta.pay.service.impl;

import com.delta.order.service.OrderProgressService;
import com.delta.order.service.OrderService;
import com.delta.pay.config.WxPayConfiguration;
import com.delta.pay.service.TransactionService;
import com.delta.product.service.ProductService;
import com.delta.system.service.SysConfigService;
import com.delta.user.service.WalletService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/** Unit-test composition of the same workflows used by the Spring transaction facade. */
public final class PaymentTestServices {
    final WxPayCallbackService callbacks;
    final WxPayQueryService queries;
    public final PaymentServiceImpl payments;

    public PaymentTestServices(TransactionService transactions, OrderService orders, OrderProgressService progress,
            WalletService wallets, ProductService products, SysConfigService configs, WxPayConfiguration wx,
            StringRedisTemplate redis, ApplicationEventPublisher events, JdbcTemplate jdbc) {
        var accounts = new PaymentAccounts(jdbc, configs, orders);
        var posting = new OrderPaymentPosting(transactions, orders, progress, wallets, products, redis, events, accounts);
        var refunds = new PaymentRefunds(jdbc, orders, wallets, transactions, events, accounts, posting);
        callbacks = new WxPayCallbackService(wx, transactions, orders, wallets, configs, jdbc, events, accounts, refunds, posting);
        queries = new WxPayQueryService(wx, orders, accounts, callbacks);
        var prepay = new WxPayPrepayService(orders, configs, wx, accounts, queries);
        payments = new PaymentServiceImpl(prepay, callbacks, queries, refunds, accounts, posting);
    }
}
