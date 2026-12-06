package com.delta.pay.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.IService;
import com.delta.common.enums.OrderStatusEnum;
import com.delta.common.event.BusinessEvent;
import com.delta.common.exception.BusinessException;
import com.delta.order.entity.Order;
import com.delta.order.service.OrderService;
import com.delta.pay.config.WxPayConfiguration;
import com.delta.pay.entity.Payment;
import com.delta.pay.service.TransactionService;
import com.delta.pay.service.WechatPayScene;
import com.delta.system.service.SysConfigService;
import com.delta.user.entity.Wallet;
import com.delta.user.service.WalletService;
import com.wechat.pay.java.core.notification.NotificationParser;
import com.wechat.pay.java.core.notification.RequestParam;
import com.wechat.pay.java.service.payments.model.Transaction;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Authenticate notifications before passing any channel result to the locked posting path. */
@Slf4j
@Service
@RequiredArgsConstructor
class WxPayCallbackService {
    private final WxPayConfiguration wxPayConfiguration;
    private final TransactionService transactionService;
    private final OrderService orderService;
    private final WalletService walletService;
    private final SysConfigService sysConfigService;
    private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher eventPublisher;
    private final PaymentAccounts accounts;
    private final PaymentRefunds refunds;
    private final OrderPaymentPosting posting;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.beans.factory.ObjectProvider<com.delta.pay.service.RewardPaymentHook> rewardHookProvider;

    /** 由当前租户的渠道客户端验签解密，再交给锁单与幂等入账逻辑。 */
    void handleWxPayV3Notify(IService<Payment> payments, String jsonData, String serial, String nonce, String timestamp, String signature) {
        log.info("处理微信支付V3回调");
        WxPayConfiguration.CachedClients clients = wxPayConfiguration.getClients();
        if (clients == null) {
            throw new BusinessException("微信支付未启用，无法处理支付回调");
        }
        NotificationParser notificationParser = clients.getNotificationParser();
        try {
            RequestParam requestParam = new RequestParam.Builder()
                    .serialNumber(serial)
                    .nonce(nonce)
                    .signature(signature)
                    .timestamp(timestamp)
                    .body(jsonData)
                    .build();

            Transaction transaction = notificationParser.parse(requestParam, Transaction.class);

            applyVerifiedTransaction(payments, transaction,clients);
        } catch (Exception e) {
            log.error("处理微信支付V3回调失败", e);
            throw new BusinessException("回调处理失败");
        }
    }

    /** 先验证退款通知，再把渠道结果交给退款状态处理；通知内容本身不能绕过本地校验。 */
    void handleWxRefundV3Notify(IService<Payment> payments, String body,String serial,String nonce,String timestamp,String signature) {
        var clients=wxPayConfiguration.getClients();if(clients==null) throw new BusinessException("支付配置不可用");
        var request=new RequestParam.Builder().serialNumber(serial).nonce(nonce).signature(signature).timestamp(timestamp).body(body).build();
        var notification=clients.getNotificationParser().parse(request,com.wechat.pay.java.service.refund.model.RefundNotification.class);
        refunds.applyRefundResult(payments, notification.getOutTradeNo(),notification.getOutRefundNo(),notification.getTransactionId(),notification.getRefundStatus(),notification.getAmount());
    }

    void applyVerifiedTransaction(IService<Payment> payments, Transaction transaction,WxPayConfiguration.CachedClients clients) {
        String outTradeNo = transaction.getOutTradeNo();
        String transactionId = transaction.getTransactionId();
        Transaction.TradeStateEnum tradeState = transaction.getTradeState();

        log.info("微信支付回调已验签解密: tradeState={}", tradeState);

        if (tradeState != Transaction.TradeStateEnum.SUCCESS) {
            log.warn("支付未成功, tradeState={}", tradeState);
            return;
        }

        Payment payment = payments.getOne(new LambdaQueryWrapper<Payment>()
                .eq(Payment::getPaymentNo, outTradeNo));
        if(payment==null) throw new BusinessException("支付单不存在");
        payment = accounts.lockOwnerThenPayment(payments, payment, payment.getId());
        var config=clients.getConfig();
        String paymentAppId = payment.getWxAppId();
        if(paymentAppId==null || paymentAppId.isBlank()) paymentAppId = legacyAppId(payment, config);
        if(!PaymentAccounts.isWechatPayment(payment) || paymentAppId==null || paymentAppId.isBlank()
                || !paymentAppId.equals(transaction.getAppid()) || !config.mchId().equals(transaction.getMchid())
                || transaction.getAmount()==null || !"CNY".equals(transaction.getAmount().getCurrency())
                || transaction.getAmount().getTotal()==null || transaction.getAmount().getTotal()!=com.delta.common.utils.Money.cents(payment.getAmount())
                || transactionId==null || transactionId.isBlank())
            throw new BusinessException("支付通知与本地支付单不一致");
        if("PAID".equals(payment.getStatus()) || (java.util.Set.of("PLAYER_DEPOSIT", "PLAYER_REWARD").contains(payment.getBizType())
                && java.util.Set.of("REFUNDING", "REFUNDED", "REFUND_FAILED").contains(payment.getStatus()))) {
            if(!transactionId.equals(payment.getWxTransactionId())) throw new BusinessException("支付交易号不一致");
            return;
        }
        if(!"PAYING".equals(payment.getStatus())) throw new BusinessException("支付单状态不允许入账，请核查订单");
        if(payments.count(new LambdaQueryWrapper<Payment>().eq(Payment::getWxTransactionId,transactionId).ne(Payment::getId,payment.getId()))>0)
            throw new BusinessException("支付交易号已使用");
        if("ORDER".equals(payment.getBizType())) {
            Order local=orderService.getById(payment.getOrderId());
            if(local==null || !local.getUserId().equals(payment.getUserId()) || local.getAmount().compareTo(payment.getAmount())!=0)
                throw new BusinessException("订单状态或金额不匹配，等待支付对账处理");
            if(java.util.Set.of("CANCELLED","REFUNDING","REFUNDED").contains(local.getStatus()) || payments.count(new LambdaQueryWrapper<Payment>().eq(Payment::getOrderId,payment.getOrderId()).eq(Payment::getBizType,"ORDER").eq(Payment::getStatus,"PAID"))>0) {
                payment.setStatus("PAID");payment.setWxTransactionId(transactionId);payment.setPaidAt(LocalDateTime.now());payments.updateById(payment);
                refunds.processRefund(payments, payment,payment.getAmount(),"迟到或重复支付自动原路退款",false);return;
            }
            if(local.getPayDeadline()!=null && local.getPayDeadline().isBefore(LocalDateTime.now())) {
                payment.setStatus("PAID");payment.setWxTransactionId(transactionId);payment.setPaidAt(LocalDateTime.now());payments.updateById(payment);
                refunds.processRefund(payments, payment,payment.getAmount(),"订单已超过支付期限，自动原路退款",false);return;
            }
            if(!OrderStatusEnum.PENDING_PAYMENT.name().equals(local.getStatus())) throw new BusinessException("订单状态异常，等待支付对账处理");
        } else if(!java.util.Set.of("RECHARGE","PLAYER_DEPOSIT","PLAYER_REWARD").contains(payment.getBizType())) throw new BusinessException("支付业务类型无效");

        if("PLAYER_DEPOSIT".equals(payment.getBizType())) {
            BigDecimal required=accounts.playerDepositRequiredAmount(payment.getUserId());
            BigDecimal alreadyPaid=accounts.playerDepositPaidAmount(payment.getUserId());
            if(alreadyPaid.add(payment.getAmount()).compareTo(required)>0) {
                payment.setStatus("PAID");
                payment.setWxTransactionId(transactionId);
                payment.setPaidAt(LocalDateTime.now());
                payments.updateById(payment);
                refunds.processRefund(payments, payment,payment.getAmount(),"押金已足额或超额，自动原路退款",false);
                log.warn("打手押金超额自动退款: paymentId={}, userId={}, required={}, alreadyPaid={}, amount={}",
                        payment.getId(),payment.getUserId(),required,alreadyPaid,payment.getAmount());
                return;
            }
        }

        payment.setStatus("PAID");
        payment.setWxTransactionId(transactionId);
        payment.setPaidAt(LocalDateTime.now());
        if (!payments.updateById(payment)) throw new IllegalStateException("支付结果未保存");

        if ("PLAYER_DEPOSIT".equals(payment.getBizType())) {
            // Keep the legacy player field pointing at the latest confirmed receipt;
            // the authoritative amount is always summed from paid payment rows.
            jdbc.update("UPDATE player p JOIN `user` u ON u.openid=p.openid " +
                            "SET p.deposit_payment_no=? WHERE u.id=? AND p.deleted=0",
                    payment.getPaymentNo(), payment.getUserId());
        }

        if ("RECHARGE".equals(payment.getBizType())) {
            creditRecharge(payment);
            return;
        }

        if ("PLAYER_REWARD".equals(payment.getBizType())) {
            var hook = rewardHookProvider == null ? null : rewardHookProvider.getIfAvailable();
            boolean settled = hook != null && hook.onRewardPaid(payment);
            if (!settled) {
                refunds.processRefund(payments, payment, payment.getAmount(), "打赏已入账或不可用，自动原路退款", false);
                log.warn("微信打赏不可入账自动退款: paymentId={}, orderId={}, userId={}",
                        payment.getId(), payment.getOrderId(), payment.getUserId());
            }
            return;
        }

        Order order = payment.getOrderId() != null ? orderService.getById(payment.getOrderId()) : null;
        if (order != null && OrderStatusEnum.PENDING_PAYMENT.name().equals(order.getStatus())) {
            String fromStatus = order.getStatus();
            order.setStatus(OrderStatusEnum.PAID.name());
            order.setUpdatedAt(LocalDateTime.now());
            orderService.updateById(order);
            posting.recordProgress(order.getId(), fromStatus, OrderStatusEnum.PAID.name(),
                    "SYSTEM", null, "微信支付成功");
            posting.incrementSalesCount(order.getProductId());

            // 支付成功，删除Redis超时取消key
            posting.deleteTimeout(order.getId());

            eventPublisher.publishEvent(new BusinessEvent(payments, "ORDER_PAID",
                    "USER", order.getUserId(), order.getId(), "订单支付成功，等待打手接单"));

            // 若下单时指定了打手，支付成功后自动指派
            if (order.getDesignatedPlayerId() != null) {
                try {
                    orderService.assignOrder(order.getId(), order.getDesignatedPlayerId());
                } catch (Exception ex) {
                    log.warn("支付成功后自动指派失败 orderId={} playerId={}", order.getId(), order.getDesignatedPlayerId(), ex);
                }
            }
        }
    }

    private void creditRecharge(Payment payment) {
        Wallet wallet = walletService.getByUserId(payment.getUserId());
        if (wallet == null) {
            walletService.initWallet(payment.getUserId());
            wallet = walletService.getByUserId(payment.getUserId());
        }
        if (wallet == null) throw new BusinessException("钱包不存在");
        BigDecimal bonus = payment.getRechargeBonus() == null ? BigDecimal.ZERO : payment.getRechargeBonus();
        BigDecimal creditAmount = payment.getAmount().add(bonus);
        BigDecimal balanceBefore = wallet.getBalance() == null ? BigDecimal.ZERO : wallet.getBalance();
        wallet.setBalance(balanceBefore.add(creditAmount));
        walletService.updateById(wallet);
        transactionService.record("RECHARGE", "USER", payment.getUserId(), creditAmount,
                balanceBefore, wallet.getBalance(), null, payment.getId(), null,
                "余额充值：充" + payment.getAmount().stripTrailingZeros().toPlainString()
                        + "送" + bonus.stripTrailingZeros().toPlainString());
    }

    private String legacyAppId(Payment payment, WxPayConfiguration.RuntimeConfig config) {
        if(WechatPayScene.OFFICIAL_ACCOUNT.payMethod().equals(payment.getPayMethod())) {
            return sysConfigService.getConfigValue("wx.pay.official-appid", "").trim();
        }
        return config.appId();
    }
}
