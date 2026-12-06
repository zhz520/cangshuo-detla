package com.delta.pay.service.impl;

import com.baomidou.mybatisplus.extension.service.IService;
import com.delta.order.service.OrderService;
import com.delta.pay.entity.Payment;
import com.delta.pay.service.RewardPaymentHook;
import com.delta.pay.service.TransactionService;
import com.delta.user.service.WalletService;
import com.wechat.pay.java.service.refund.model.Amount;
import com.wechat.pay.java.service.refund.model.Status;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PlayerRewardRefundBoundaryTest {

    @Test
    void refundingPlayerRewardNeverTouchesOrderStatusAndNotifiesRewardHook() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        OrderService orderService = mock(OrderService.class);
        WalletService walletService = mock(WalletService.class);
        TransactionService transactionService = mock(TransactionService.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        PaymentAccounts accounts = mock(PaymentAccounts.class);
        OrderPaymentPosting posting = mock(OrderPaymentPosting.class);
        RewardPaymentHook rewardHook = mock(RewardPaymentHook.class);
        @SuppressWarnings("unchecked")
        IService<Payment> payments = mock(IService.class);

        PaymentRefunds refunds = new PaymentRefunds(jdbc, orderService, walletService, transactionService, publisher, accounts, posting);
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<RewardPaymentHook> provider = mock(org.springframework.beans.factory.ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(rewardHook);
        ReflectionTestUtils.setField(refunds, "rewardHookProvider", provider);

        Payment payment = new Payment();
        payment.setId(501L);
        payment.setPaymentNo("PAY_REWARD_501");
        payment.setWxTransactionId("WX_TX_501");
        payment.setOrderId(9001L);
        payment.setUserId(77L);
        payment.setBizType("PLAYER_REWARD");
        payment.setPayMethod(com.delta.pay.service.WechatPayScene.H5.payMethod());
        payment.setAmount(new BigDecimal("20.00"));
        payment.setStatus("PAID");
        when(accounts.lockPayment(payments, 501L)).thenReturn(payment);
        when(payments.getOne(any())).thenReturn(payment);
        when(payments.updateById(payment)).thenReturn(true);

        refunds.refundPlayerReward(payments, 501L, new BigDecimal("20.00"), "管理员撤回打赏");
        assertThat(payment.getStatus()).isEqualTo("REFUNDING");
        verify(orderService, never()).getById(any());
        verify(orderService, never()).updateById(any());

        Amount wxAmount = new Amount();
        wxAmount.setTotal(2000L);
        wxAmount.setRefund(2000L);
        wxAmount.setCurrency("CNY");
        String originalRefundNo = payment.getRefundNo();
        refunds.applyRefundResult(payments, "PAY_REWARD_501", originalRefundNo, "WX_TX_501", Status.ABNORMAL, wxAmount);
        assertThat(payment.getStatus()).isEqualTo("REFUND_FAILED");
        assertThatThrownBy(() -> refunds.refundPlayerReward(payments, 501L, new BigDecimal("20.00"), "重试"))
                .isInstanceOf(com.delta.common.exception.BusinessException.class);
        assertThat(payment.getRefundNo()).isEqualTo(originalRefundNo);
        verify(rewardHook).onRewardRefundFailed(payment);
        verifyNoInteractions(publisher);
        refunds.applyRefundResult(payments, "PAY_REWARD_501", originalRefundNo, "WX_TX_501", Status.SUCCESS, wxAmount);
        assertThat(payment.getStatus()).isEqualTo("REFUNDED");
        verify(orderService, never()).getById(any());
        verify(orderService, never()).updateById(any());
        verify(rewardHook).onRewardRefundSucceeded(payment);
        verifyNoInteractions(publisher);
    }
}
