package com.delta.admin.tenant;

import com.delta.common.job.task.OrderAutoCancelTask;
import com.delta.common.listener.OrderPayTimeoutListener;
import com.delta.common.mapper.ScheduledTaskMapper;
import com.delta.common.order.ExpiredOrderCancellation;
import com.delta.common.tenant.*;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.DefaultMessage;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class OrderTimeoutTenantTest {
    private TenantRegistry registry(boolean shared) {
        var properties = new TenantProperties();
        properties.setEnabled(shared);
        for (var id : List.of("alpha", "beta", "inactive")) {
            var tenant = new TenantProperties.Tenant();
            tenant.setHosts(List.of(id + ".example.test"));
            tenant.setActive(!"inactive".equals(id));
            properties.getTenants().put(id, tenant);
        }
        return new TenantRegistry(properties);
    }

    @Test void scanKeepsTheSameOrderIdInSeparateActiveScopes() {
        var tasks = mock(ScheduledTaskMapper.class);
        var cancel = mock(ExpiredOrderCancellation.class);
        var scanned = new ArrayList<String>();
        var cancelled = new ArrayList<String>();
        when(tasks.selectExpiredPendingOrderIds()).thenAnswer(call -> {
            scanned.add(TenantContext.requireId());
            return List.of(17L);
        });
        when(cancel.cancel(17L)).thenAnswer(call -> cancelled.add(TenantContext.requireId()));
        try (var jobs = new LeasedTenantJobs(registry(true), mock(ScheduleLeaseStore.class, call -> true),
                event -> {}, "qa", 30000, 900000)) {
            new OrderAutoCancelTask(tasks, cancel, jobs).execute();
        }
        assertThat(scanned).containsExactlyInAnyOrder("alpha", "beta");
        assertThat(cancelled).containsExactlyElementsOf(scanned);
        assertThat(TenantContext.currentIdOrNull()).isNull();
    }

    @Test void redisExpiryUsesOnlyTheKeyFormatForItsDeployment() {
        var cancel = mock(ExpiredOrderCancellation.class);
        var calls = new ArrayList<String>();
        when(cancel.cancel(17L)).thenAnswer(call -> calls.add(TenantContext.currentIdOrNull()));
        var container = mock(RedisMessageListenerContainer.class);
        for (boolean shared : List.of(true, false)) {
            var listener = new OrderPayTimeoutListener(container, cancel, registry(shared));
            for (String prefix : List.of("delta:beta:", "", "delta:inactive:", "delta:alpha:", "delta:unknown:")) {
                var key = (prefix + "order:pay_timeout:17").getBytes(StandardCharsets.UTF_8);
                listener.onMessage(new DefaultMessage(new byte[0], key), null);
                assertThat(TenantContext.currentIdOrNull()).isNull();
            }
            assertThat(calls).containsExactlyElementsOf(shared ? List.of("beta", "alpha") : java.util.Collections.singletonList(null));
            calls.clear();
        }
    }
}
