package com.delta.pay.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.IService;
import com.delta.common.event.BusinessEvent;
import com.delta.common.exception.BusinessException;
import com.delta.common.utils.IdGenerator;
import com.delta.order.entity.Order;
import com.delta.order.service.OrderService;
import com.delta.pay.entity.Payment;
import com.delta.pay.service.PaymentService;
import com.delta.pay.service.TransactionService;
import com.delta.user.entity.Wallet;
import com.delta.user.service.WalletService;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Refund approval, durable channel requests and validated finalization within the caller transaction. */
@Slf4j
@Service
@RequiredArgsConstructor
class PaymentRefunds {
    private final JdbcTemplate jdbc;
    private final OrderService orderService;
    private final WalletService walletService;
    private final TransactionService transactionService;
    private final ApplicationEventPublisher eventPublisher;
    private final PaymentAccounts accounts;
    private final OrderPaymentPosting posting;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.beans.factory.ObjectProvider<com.delta.pay.service.RewardPaymentHook> rewardHookProvider;

    private com.delta.pay.service.RewardPaymentHook rewardHook() {
        return rewardHookProvider == null ? null : rewardHookProvider.getIfAvailable();
    }

    void refundPlayerDeposit(IService<Payment> payments, Long paymentId, Long userId, BigDecimal amount, String reason) {
        if (paymentId == null || userId == null) throw new BusinessException(400, "押金退款参数不完整");
        com.delta.common.utils.Money.positive(amount);
        Payment payment = accounts.lockPayment(payments, paymentId);
        if (!"PLAYER_DEPOSIT".equals(payment.getBizType()) || !userId.equals(payment.getUserId()))
            throw new BusinessException(403, "押金支付记录不属于当前打手");
        if (amount.compareTo(payment.getAmount()) != 0) throw new BusinessException(400, "押金须按原支付单整笔退款");
        if ("REFUNDED".equals(payment.getStatus())) return;
        if ("REFUNDING".equals(payment.getStatus())) {
            if (amount.compareTo(payment.getRefundAmount() == null ? BigDecimal.ZERO : payment.getRefundAmount()) == 0
                    && java.util.Objects.equals(reason, payment.getRefundReason())) return;
            throw new BusinessException(409, "该押金已有退款正在处理");
        }
        if ("REFUND_FAILED".equals(payment.getStatus())) {
            // Only a confirmed CLOSED result permits allocating a new refund number.
            if (jdbc.queryForObject("SELECT COUNT(*) FROM player_deposit_refund WHERE payment_id=? " +
                            "AND status='REFUNDING' AND active_payment_id=? AND channel_refund_no=?", Long.class,
                    paymentId, paymentId, payment.getRefundNo()) != 1)
                throw new BusinessException(409, "原押金退款状态未核实");
            payment.setStatus("PAID");
        } else if (!"PAID".equals(payment.getStatus())) {
            throw new BusinessException(409, "该押金当前不可退款");
        }
        processRefund(payments, payment, amount, reason, false);
        syncDepositRefund(payments, payment, null);
    }

    /** 锁定原退款申请并复核终审决定，再按其对应支付单执行退款。 */
    void executeApprovedRefund(IService<Payment> payments, Long refundRequestId) {
        if(refundRequestId==null) throw new BusinessException(400,"退款申请ID不能为空");
        var requests=jdbc.queryForList("SELECT order_id,payment_id,amount,reason,status,admin_id,admin_decision " +
                "FROM refund_request WHERE id=? FOR UPDATE",refundRequestId);
        if(requests.isEmpty()) throw new BusinessException(404,"退款申请不存在");
        var request=requests.get(0);
        String requestStatus=String.valueOf(request.get("status"));
        if(!java.util.Set.of("ADMIN_APPROVED","PROCESSING").contains(requestStatus)
                || request.get("admin_id")==null || !"APPROVED".equals(String.valueOf(request.get("admin_decision"))))
            throw new BusinessException(403,"退款申请尚未取得管理员批准");
        Object paymentId=request.get("payment_id");
        if(paymentId==null) throw new BusinessException(409,"退款申请没有关联支付记录");
        BigDecimal refundAmount=(BigDecimal)request.get("amount");
        com.delta.common.utils.Money.positive(refundAmount);
        Payment payment=accounts.lockPayment(payments, ((Number)paymentId).longValue());
        if(!"ORDER".equals(payment.getBizType()) || payment.getOrderId()==null || !payment.getOrderId().equals(((Number)request.get("order_id")).longValue()))
            throw new BusinessException(409,"退款申请与支付订单不一致");
        if("REFUNDED".equals(payment.getStatus())) return;
        if("REFUNDING".equals(payment.getStatus())) {
            if(refundAmount.compareTo(payment.getRefundAmount()==null?BigDecimal.ZERO:payment.getRefundAmount())==0
                    && String.valueOf(request.get("reason")).equals(payment.getRefundReason())) return;
            throw new BusinessException(409,"支付记录已有其他退款正在处理");
        }
        if(!"PAID".equals(payment.getStatus())) throw new BusinessException(409,"该支付记录不可退款");
        if(refundAmount.compareTo(payment.getAmount())>0) throw new BusinessException("退款金额不可超过支付金额");
        processRefund(payments, payment,refundAmount,String.valueOf(request.get("reason")),true);
    }

    void processRefund(IService<Payment> payments, Payment payment, BigDecimal refundAmount, String reason, boolean refreshOrder) {
        com.delta.common.utils.Money.positive(refundAmount);
        payment.setRefundNo(IdGenerator.nextPaymentNo());payment.setRefundAmount(refundAmount);payment.setRefundReason(reason);
        if("BALANCE".equals(payment.getPayMethod())) {
            Wallet wallet=walletService.getByUserId(payment.getUserId());
            if(wallet==null) throw new BusinessException("钱包不存在");
            BigDecimal before=wallet.getBalance();wallet.setBalance(before.add(refundAmount));walletService.updateById(wallet);
            transactionService.record("REFUND","USER",payment.getUserId(),refundAmount,before,wallet.getBalance(),payment.getOrderId(),payment.getId(),null,"退款: "+reason);
            payment.setStatus("REFUNDED");payment.setRefundTime(LocalDateTime.now());
        } else if(PaymentAccounts.isWechatPayment(payment)) {
            // This row is a durable outbox. External calls happen only after the DB transaction commits.
            payment.setStatus("REFUNDING");
        } else throw new BusinessException("支付方式无效");
        if (!payments.updateById(payment)) throw new IllegalStateException("退款状态未保存");
        if(refreshOrder) updateRefundOrder(payments, payment);
    }

    void refundPlayerReward(IService<Payment> payments, Long paymentId, BigDecimal amount, String reason) {
        if (paymentId == null) throw new BusinessException(400, "打赏退款参数不完整");
        com.delta.common.utils.Money.positive(amount);
        Payment payment = accounts.lockPayment(payments, paymentId);
        if (!"PLAYER_REWARD".equals(payment.getBizType()) || !PaymentAccounts.isWechatPayment(payment))
            throw new BusinessException(400, "非微信打赏支付单");
        if (amount.compareTo(payment.getAmount()) != 0) throw new BusinessException(400, "打赏须按原支付单整笔原路退款");
        if ("REFUNDED".equals(payment.getStatus())) return;
        if ("REFUNDING".equals(payment.getStatus())) return;
        if (!"PAID".equals(payment.getStatus())) {
            throw new BusinessException(409, "该打赏支付单当前状态不支持退款");
        }
        processRefund(payments, payment, amount, reason, false);
    }

    private void updateRefundOrder(IService<Payment> payments, Payment payment) {
        if(payment.getOrderId()==null || !"ORDER".equals(payment.getBizType())) return;
        if(payments.count(new LambdaQueryWrapper<Payment>().eq(Payment::getOrderId,payment.getOrderId()).eq(Payment::getBizType,"ORDER").eq(Payment::getStatus,"PAID").ne(Payment::getId,payment.getId()))>0) return;
        Order order=orderService.getById(payment.getOrderId());if(order==null) return;
        String next="REFUNDED".equals(payment.getStatus())?"REFUNDED":"REFUNDING";
        String previous=order.getStatus();if(next.equals(previous)) return;
        order.setStatus(next);orderService.updateById(order);
        posting.recordProgress(order.getId(),previous,next,"SYSTEM",null,"REFUNDED".equals(next)?"退款成功":"退款处理中");
        if("REFUNDED".equals(next)) eventPublisher.publishEvent(new BusinessEvent(payments,"ORDER_REFUNDED","USER",order.getUserId(),order.getId(),"订单已退款"));
    }

    void acceptRefundResult(IService<Payment> payments, com.wechat.pay.java.service.refund.model.Refund result) {
        applyRefundResult(payments, result.getOutTradeNo(),result.getOutRefundNo(),result.getTransactionId(),result.getStatus(),result.getAmount());
    }

    /** 按本地支付单加锁，核对退款编号、交易关联与金额后才应用渠道状态。 */
    void applyRefundResult(IService<Payment> payments, String paymentNo,String refundNo,String transactionId,com.wechat.pay.java.service.refund.model.Status status,com.wechat.pay.java.service.refund.model.Amount amount) {
        Payment candidate=payments.getOne(new LambdaQueryWrapper<Payment>().eq(Payment::getPaymentNo,paymentNo));
        if(candidate==null) throw new BusinessException("退款支付单不存在");
        Payment payment=accounts.lockPayment(payments, candidate.getId());
        validateRefundNotification(payment,refundNo,transactionId,amount);
        if("REFUNDED".equals(payment.getStatus())) return;
        boolean retryableFailed = ("PLAYER_DEPOSIT".equals(payment.getBizType()) || "PLAYER_REWARD".equals(payment.getBizType()))
                && "REFUND_FAILED".equals(payment.getStatus());
        if(!"REFUNDING".equals(payment.getStatus()) && !retryableFailed) throw new BusinessException("退款状态不允许处理");
        if(retryableFailed && status != com.wechat.pay.java.service.refund.model.Status.SUCCESS) return;
        if(status==com.wechat.pay.java.service.refund.model.Status.SUCCESS) {
            payment.setStatus("REFUNDED");payment.setRefundTime(LocalDateTime.now());payments.updateById(payment);updateRefundOrder(payments, payment);
            syncDepositRefund(payments, payment, null);
            var hook = rewardHook();
            if ("PLAYER_REWARD".equals(payment.getBizType()) && hook != null) hook.onRewardRefundSucceeded(payment);
        } else if(status==com.wechat.pay.java.service.refund.model.Status.CLOSED || status==com.wechat.pay.java.service.refund.model.Status.ABNORMAL) {
            payment.setStatus("REFUND_FAILED");payments.updateById(payment);
            boolean closed = status == com.wechat.pay.java.service.refund.model.Status.CLOSED;
            syncDepositRefund(payments, payment, closed ? PaymentService.DEPOSIT_REFUND_CLOSED : "渠道退款异常，请在商户平台处理原退款单");
            var hook = rewardHook();
            if ("PLAYER_REWARD".equals(payment.getBizType()) && hook != null) hook.onRewardRefundFailed(payment);
            if ("ORDER".equals(payment.getBizType()))
                eventPublisher.publishEvent(new BusinessEvent(payments,"ORDER_REFUND_FAILED","USER",payment.getUserId(),
                        payment.getOrderId(),"微信退款失败或关闭，请维护人员核查后重试"));
            log.error("微信退款需人工核查: paymentId={}, status={}",payment.getId(),status);
        }
    }

    private void syncDepositRefund(IService<Payment> payments, Payment payment, String error) {
        if (!"PLAYER_DEPOSIT".equals(payment.getBizType())) return;
        if ("REFUNDING".equals(payment.getStatus())) {
            jdbc.update("UPDATE player_deposit_refund SET status='REFUNDING',channel_refund_no=?," +
                            "last_error=NULL,updated_at=CURRENT_TIMESTAMP WHERE payment_id=? AND status IN ('PENDING','REFUNDING')",
                    payment.getRefundNo(), payment.getId());
            return;
        }
        String status = "REFUNDED".equals(payment.getStatus()) ? "REFUNDED" : "FAILED";
        boolean success = "REFUNDED".equals(status);
        int changed = jdbc.update("UPDATE player_deposit_refund SET status=?,active_payment_id=?,channel_refund_no=?," +
                        "last_error=?,completed_at=?,updated_at=CURRENT_TIMESTAMP WHERE payment_id=? AND " +
                        "(status IN ('PENDING','REFUNDING') OR (status='FAILED' AND channel_refund_no=?))",
                status, success ? null : payment.getId(), payment.getRefundNo(), error,
                success ? LocalDateTime.now() : null, payment.getId(), payment.getRefundNo());
        if (changed > 0 && PaymentAccounts.isWechatPayment(payment)) {
            var deposit = jdbc.queryForMap("SELECT id,player_id FROM player_deposit_refund WHERE payment_id=? " +
                    "AND channel_refund_no=?", payment.getId(), payment.getRefundNo());
            eventPublisher.publishEvent(BusinessEvent.refund(payments, success ? "REFUND_SUCCEEDED" : "REFUND_FAILED",
                    "PLAYER", ((Number)deposit.get("player_id")).longValue(), null,
                    success ? "押金退款已原路退回" : "押金退款未完成，请查看处理进度", ((Number)deposit.get("id")).longValue()));
        }
    }

    static void validateRefundNotification(Payment payment,String refundNo,String transactionId, com.wechat.pay.java.service.refund.model.Amount amount) {
        String notifyCurrency=amount==null?null:amount.getCurrency();
        boolean currencyMatches=notifyCurrency==null||notifyCurrency.isBlank()||"CNY".equalsIgnoreCase(notifyCurrency);
        boolean detailsMatch=PaymentAccounts.isWechatPayment(payment)
                && java.util.Objects.equals(refundNo,payment.getRefundNo())
                && amount!=null && payment.getAmount()!=null && payment.getRefundAmount()!=null
                && currencyMatches
                && Long.valueOf(com.delta.common.utils.Money.cents(payment.getAmount())).equals(amount.getTotal())
                && Long.valueOf(com.delta.common.utils.Money.cents(payment.getRefundAmount())).equals(amount.getRefund());
        if(!detailsMatch) rejectRefundNotification(payment,refundNo,transactionId,amount,"field_mismatch");
        // A completed refund can receive delayed duplicate notifications. Some historical rows
        // predate wx_transaction_id persistence, so a missing stored or incoming id is accepted
        // only when the refund number and both amounts already match the completed local record.
        if("REFUNDED".equals(payment.getStatus())) {
            if(transactionId!=null && !transactionId.isBlank() && payment.getWxTransactionId()!=null
                    && !transactionId.equals(payment.getWxTransactionId()))
                rejectRefundNotification(payment,refundNo,transactionId,amount,"completed_transaction_mismatch");
            log.info("退款重复通知已幂等忽略: paymentId={}, localRefundNo={}",
                    payment.getId(),maskRefundNo(payment.getRefundNo()));
            return;
        }
        if(transactionId==null || !transactionId.equals(payment.getWxTransactionId()))
            rejectRefundNotification(payment,refundNo,transactionId,amount,"inflight_transaction_mismatch");
    }

    private static void rejectRefundNotification(Payment payment,String notifyRefundNo,String notifyTransactionId, com.wechat.pay.java.service.refund.model.Amount notifyAmount,String reason) {
        log.warn("退款通知校验失败: reason={}, paymentId={}, localStatus={}, localRefundNo={}, notifyRefundNo={}, "
                        + "localAmountCents={}, localRefundCents={}, notifyTotalCents={}, notifyRefundCents={}, "
                        + "notifyCurrencyIsCny={}, notifyTransactionIdPresent={}, storedTransactionIdPresent={}, "
                        + "transactionIdMatches={}",
                reason,payment.getId(),payment.getStatus(),maskRefundNo(payment.getRefundNo()),
                maskRefundNo(notifyRefundNo),centsOrNull(payment.getAmount()),centsOrNull(payment.getRefundAmount()),
                notifyAmount==null?null:notifyAmount.getTotal(),notifyAmount==null?null:notifyAmount.getRefund(),
                notifyAmount!=null && "CNY".equals(notifyAmount.getCurrency()),
                notifyTransactionId!=null&&!notifyTransactionId.isBlank(),payment.getWxTransactionId()!=null,
                java.util.Objects.equals(notifyTransactionId,payment.getWxTransactionId()));
        throw new BusinessException("退款通知与本地退款单不一致");
    }

    private static Long centsOrNull(BigDecimal amount) {
        return amount==null?null:Long.valueOf(com.delta.common.utils.Money.cents(amount));
    }

    private static String maskRefundNo(String refundNo) {
        if(refundNo==null||refundNo.isBlank()) return "null";
        if(refundNo.length()<=8) return refundNo.substring(0,Math.min(2,refundNo.length()))+"***";
        return refundNo.substring(0,4)+"***"+refundNo.substring(refundNo.length()-4);
    }
}
