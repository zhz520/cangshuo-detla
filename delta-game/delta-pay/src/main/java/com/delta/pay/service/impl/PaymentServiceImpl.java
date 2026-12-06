package com.delta.pay.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.delta.pay.entity.Payment;
import com.delta.pay.mapper.PaymentMapper;
import com.delta.pay.service.PaymentService;
import com.delta.pay.service.WechatPayScene;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Public transaction boundary. Internal workflows use this existing payment repository in the same transaction;
 * in particular, query compensation never opens a second transaction or bypasses verified posting checks. */
/** 按订单、充值和押金场景管理支付单，余额扣款和支付入账使用事务，渠道通知交给验签服务。 */
@Service
@RequiredArgsConstructor
public class PaymentServiceImpl extends ServiceImpl<PaymentMapper, Payment> implements PaymentService {
    private final WxPayPrepayService prepay;
    private final WxPayCallbackService callbacks;
    private final WxPayQueryService queries;
    private final PaymentRefunds refunds;
    private final PaymentAccounts accounts;
    private final OrderPaymentPosting posting;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Payment createWxPayment(Long orderId, Long userId, WechatPayScene scene, String wxAppId) {
        return prepay.createWxPayment(this, orderId, userId, scene, wxAppId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Payment createPlayerDepositPayment(Long userId, WechatPayScene scene, String wxAppId) {
        return prepay.createPlayerDepositPayment(this, userId, scene, wxAppId);
    }

    @Override
    public BigDecimal playerDepositRequiredAmount(Long userId) {
        return accounts.playerDepositRequiredAmount(userId);
    }

    @Override
    public BigDecimal playerDepositPaidAmount(Long userId) {
        return accounts.playerDepositPaidAmount(userId);
    }

    @Override
    public String latestPaidPlayerDepositNo(Long userId) {
        return accounts.latestPaidPlayerDepositNo(userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Payment createRechargePayment(String packageId, Long userId, WechatPayScene scene, String wxAppId) {
        return prepay.createRechargePayment(this, packageId, userId, scene, wxAppId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Payment createPlayerRewardPayment(Long orderId, Long userId, BigDecimal amount, WechatPayScene scene, String wxAppId) {
        return prepay.createPlayerRewardPayment(this, orderId, userId, amount, scene, wxAppId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void refundPlayerReward(Long paymentId, BigDecimal amount, String reason) {
        refunds.refundPlayerReward(this, paymentId, amount, reason);
    }

    @Override
    public boolean verifyPlayerDepositPayment(String paymentNo, Long userId) {
        return accounts.verifyPlayerDepositPayment(this, paymentNo, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void refundPlayerDeposit(Long paymentId, Long userId, BigDecimal amount, String reason) {
        refunds.refundPlayerDeposit(this, paymentId, userId, amount, reason);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Payment createBalancePayment(Long orderId, Long userId) {
        return posting.createBalancePayment(this, orderId, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public java.util.List<Payment> createBatchBalancePayment(String batchNo, Long userId) {
        return posting.createBatchBalancePayment(this, batchNo, userId);
    }

    @Override
    @Transactional(rollbackFor=Exception.class, isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public void handleWxPayV3Notify(String jsonData, String serial, String nonce, String timestamp, String signature) {
        callbacks.handleWxPayV3Notify(this, jsonData, serial, nonce, timestamp, signature);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void executeApprovedRefund(Long refundRequestId) {
        refunds.executeApprovedRefund(this, refundRequestId);
    }

    @Override
    @Transactional(rollbackFor=Exception.class)
    public void handleWxRefundV3Notify(String body,String serial,String nonce,String timestamp,String signature) {
        callbacks.handleWxRefundV3Notify(this, body, serial, nonce, timestamp, signature);
    }

    @Override
    @Transactional(rollbackFor=Exception.class)
    public void acceptRefundResult(com.wechat.pay.java.service.refund.model.Refund result) {
        refunds.acceptRefundResult(this, result);
    }

    @Override
    @Transactional(rollbackFor=Exception.class, isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public void reconcilePayment(Long paymentId) {
        reconcilePayment(paymentId, false);
    }

    @Override
    @Transactional(rollbackFor=Exception.class, isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public void reconcilePayment(Long paymentId, boolean closeUnpaid) {
        queries.reconcilePayment(this, paymentId, closeUnpaid);
    }

    @Override
    @Transactional(rollbackFor=Exception.class)
    public boolean closeWxPayment(Long orderId,Long userId) {
        return queries.closeWxPayment(this, orderId, userId);
    }
}
