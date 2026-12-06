package com.delta.pay.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.IService;
import com.delta.common.exception.BusinessException;
import com.delta.order.entity.Order;
import com.delta.order.service.OrderService;
import com.delta.pay.config.WxPayConfiguration;
import com.delta.pay.entity.Payment;
import com.delta.pay.service.WechatPayScene;
import com.wechat.pay.java.service.payments.model.Transaction;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Only a successful authenticated SDK query follows the same posting path as a verified notification. */
@Service
@RequiredArgsConstructor
class WxPayQueryService {
    private final WxPayConfiguration wxPayConfiguration;
    private final OrderService orderService;
    private final PaymentAccounts accounts;
    private final WxPayCallbackService callbacks;
    enum PendingPaymentResolution { PAID, CLOSED, PROCESSING }

    void reconcilePayment(IService<Payment> payments, Long paymentId, boolean closeUnpaid) {
        Payment payment=accounts.lockPayment(payments, paymentId);
        if(!"PAYING".equals(payment.getStatus()) || !PaymentAccounts.isWechatPayment(payment)) return;
        var clients=wxPayConfiguration.getClients();if(clients==null) return;
        resolvePendingPayment(payments, payment,clients,closeUnpaid);
    }

    boolean closeWxPayment(IService<Payment> payments, Long orderId,Long userId) {
        Order order=orderService.getById(orderId);
        if(order==null || !userId.equals(order.getUserId())) throw new BusinessException(404,"订单不存在");
        var pending=payments.list(new LambdaQueryWrapper<Payment>().eq(Payment::getOrderId,orderId).eq(Payment::getBizType,"ORDER").eq(Payment::getStatus,"PAYING")
                .in(Payment::getPayMethod,"WECHAT",WechatPayScene.MINIAPP.payMethod(),
                        WechatPayScene.OFFICIAL_ACCOUNT.payMethod(),WechatPayScene.H5.payMethod()).last("FOR UPDATE"));
        if(pending.isEmpty()) return true;
        var clients=wxPayConfiguration.getClients();if(clients==null) throw new BusinessException(503,"暂时无法确认微信支付状态，请稍后重试");
        for(Payment payment:pending) {
            PendingPaymentResolution resolution=resolvePendingPayment(payments, payment,clients,true);
            if(resolution==PendingPaymentResolution.PAID) return false;
            if(resolution==PendingPaymentResolution.PROCESSING)
                throw new BusinessException(409,"微信支付正在处理中，请稍后刷新");
        }
        return true;
    }

    PendingPaymentResolution resolvePendingPayment(IService<Payment> payments, Payment payment, WxPayConfiguration.CachedClients clients, boolean closeUnpaid) {
        Transaction result;
        try {
            var query=new com.wechat.pay.java.service.payments.jsapi.model.QueryOrderByOutTradeNoRequest();
            query.setMchid(clients.getConfig().mchId());
            query.setOutTradeNo(payment.getPaymentNo());
            result=clients.getJsapiService().queryOrderByOutTradeNo(query);
        } catch(com.wechat.pay.java.core.exception.ServiceException error) {
            if(remoteOrderAbsentOrClosed(error)) {
                markPaymentClosed(payments, payment.getId());
                return PendingPaymentResolution.CLOSED;
            }
            throw new BusinessException(503,"暂时无法确认微信支付状态，请稍后重试");
        }
        Transaction.TradeStateEnum state=result==null ? null : result.getTradeState();
        if(state==null) throw new BusinessException(503,"微信支付状态暂不可确认，请稍后重试");
        if(state==Transaction.TradeStateEnum.SUCCESS) {
            callbacks.applyVerifiedTransaction(payments, result,clients);
            return PendingPaymentResolution.PAID;
        }
        if(state==Transaction.TradeStateEnum.CLOSED || state==Transaction.TradeStateEnum.REVOKED
                || state==Transaction.TradeStateEnum.PAYERROR || state==Transaction.TradeStateEnum.REFUND) {
            markPaymentClosed(payments, payment.getId());
            return PendingPaymentResolution.CLOSED;
        }
        if(state==Transaction.TradeStateEnum.USERPAYING || state==Transaction.TradeStateEnum.ACCEPT)
            return PendingPaymentResolution.PROCESSING;
        if(state!=Transaction.TradeStateEnum.NOTPAY)
            throw new BusinessException(503,"微信支付状态暂不可确认，请稍后重试");
        if(!closeUnpaid) return PendingPaymentResolution.PROCESSING;
        try {
            var close=new com.wechat.pay.java.service.payments.jsapi.model.CloseOrderRequest();
            close.setMchid(clients.getConfig().mchId());
            close.setOutTradeNo(payment.getPaymentNo());
            clients.getJsapiService().closeOrder(close);
        } catch(com.wechat.pay.java.core.exception.ServiceException error) {
            if(!remoteOrderAbsentOrClosed(error)) {
                if("ORDERPAID".equals(error.getErrorCode()))
                    throw new BusinessException(409,"微信支付可能已完成，请稍后刷新");
                throw new BusinessException(503,"暂时无法关闭微信支付，请稍后重试");
            }
        }
        markPaymentClosed(payments, payment.getId());
        return PendingPaymentResolution.CLOSED;
    }

    private boolean remoteOrderAbsentOrClosed(com.wechat.pay.java.core.exception.ServiceException error) {
        return "ORDER_NOT_EXIST".equals(error.getErrorCode()) || "RESOURCE_NOT_EXISTS".equals(error.getErrorCode())
                || "ORDER_CLOSED".equals(error.getErrorCode());
    }

    private void markPaymentClosed(IService<Payment> payments, Long paymentId) {
        Payment update=new Payment();
        update.setId(paymentId);
        update.setStatus("CLOSED");
        payments.updateById(update);
    }
}
