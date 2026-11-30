package com.delta.pay.service;

import com.delta.pay.config.WxPayConfiguration;
import com.delta.pay.entity.Payment;
import com.delta.system.service.SysConfigService;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WxPaymentRecoveryTaskTest {

    @Test
    void expiredPayingOrderIsReconciledWithPermissionToCloseUnpaid() {
        PaymentService payments = mock(PaymentService.class);
        WxPayConfiguration configuration = mock(WxPayConfiguration.class);
        SysConfigService configs = mock(SysConfigService.class);
        WxPayConfiguration.CachedClients clients = mock(WxPayConfiguration.CachedClients.class);

        when(configuration.isEnabled()).thenReturn(true);
        when(configuration.getClients()).thenReturn(clients);
        when(configs.getConfigValue("wx.pay.pending-close-hours", "24")).thenReturn("24");

        Payment old = new Payment();
        old.setId(17L);
        old.setStatus("PAYING");
        old.setPayMethod("WECHAT_OFFICIAL");
        old.setCreatedAt(LocalDateTime.now().minusHours(48));
        when(payments.list(any(Wrapper.class))).thenReturn(List.of()).thenReturn(List.of(old));

        var store = mock(com.delta.common.tenant.ScheduleLeaseStore.class, invocation -> true);
        try (var jobs = com.delta.admin.tenant.LocalScheduledFixture.single(store)) {
            new WxPaymentRecoveryTask(payments, configuration, configs, jobs).recover();
        }

        verify(payments).reconcilePayment(eq(17L), eq(true));
        String key = "delta:schedule:fixture:single:wechat-payment-recovery";
        var token = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(store).acquire(eq(key), token.capture(), eq(java.time.Duration.ofSeconds(30)));
        verify(store).release(key, token.getValue());
    }
}
