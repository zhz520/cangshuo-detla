package com.delta.admin.controller;

import com.delta.system.controller.SysConfigController;
import com.delta.system.entity.SysConfig;
import com.delta.system.service.SysConfigService;
import com.delta.system.service.impl.SysConfigServiceImpl;
import com.delta.common.redis.service.RedisService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

class SysConfigControllerRepairTest {
    // Real service orchestration, with only the persistence/cache boundary stubbed.
    private SysConfigService store() {
        var service = spy(new SysConfigServiceImpl(mock(RedisService.class), new ObjectMapper(), java.util.Optional.empty()));
        doReturn(true).when(service).exists(any());
        doReturn(null).when(service).getOne(any());
        doReturn("true").when(service).getConfigValue("player.deposit_required", "true");
        doReturn(true).when(service).updateById(any(SysConfig.class));
        return service;
    }

    @Test
    void persistenceFailureKeepsTheRequestTraceButNeverLogsTheOpaqueDatabaseError() {
        SysConfigService service = store();
        SysConfig broken = new SysConfig();
        broken.setId(33L);
        broken.setConfigKey("wechat.official.staff_redirect_url");
        broken.setConfigName("old");
        doReturn(List.of(broken)).when(service).list(org.mockito.ArgumentMatchers.<com.baomidou.mybatisplus.core.conditions.Wrapper<SysConfig>>any());
        doThrow(new IllegalStateException("fixture-opaque-database-value")).when(service).updateById(any(SysConfig.class));
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger("com.delta.system");
        var events = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>() {
            @Override protected void append(ch.qos.logback.classic.spi.ILoggingEvent event) {
                event.prepareForDeferredProcessing();
                super.append(event);
            }
        };
        events.start();
        logger.addAppender(events);
        var trace = com.delta.common.observability.LogContext.request().withPrincipal(java.util.Map.of("userType", "ADMIN"));
        try (var tenant = com.delta.common.tenant.TenantContext.open("alpha"); var scope = trace.open()) {
            assertThat(new SysConfigController(service).list().getData()).hasSize(1);
        } finally {
            logger.detachAppender(events);
            events.stop();
        }
        assertThat(events.list).filteredOn(e -> e.getMessage().startsWith("Failed to persist repaired")).singleElement()
                .satisfies(e -> {
                    assertThat(e.getMDCPropertyMap()).containsEntry("traceId", trace.traceId())
                            .containsEntry("tenantId", "alpha").containsEntry("role", "ADMIN");
                    assertThat(e.getFormattedMessage()).contains("IllegalStateException")
                            .doesNotContain("fixture-opaque", broken.getConfigKey());
                    assertThat(e.getThrowableProxy()).isNull();
                });
    }

    @Test
    void repairsAndPersistsMojibakeMetadataBeforeReturningTheList() {
        SysConfigService service = store();
        SysConfig broken = new SysConfig();
        broken.setId(7L);
        broken.setConfigKey("wechat.official.staff_redirect_url");
        broken.setConfigName("管理员与客服绑定回调页");
        broken.setConfigGroup("å…¬ä¼—å\u008f·é€šçŸ¥");
        broken.setRemark("绑定回调页");
        doReturn(new ArrayList<>(List.of(broken))).when(service).list(org.mockito.ArgumentMatchers.
                <com.baomidou.mybatisplus.core.conditions.Wrapper<SysConfig>>any());

        SysConfig returned = new SysConfigController(service).list().getData().get(0);

        assertThat(returned.getConfigGroup()).isEqualTo("公众号通知");
        var patch = org.mockito.ArgumentCaptor.forClass(SysConfig.class);
        verify(service).updateById(patch.capture());
        assertThat(patch.getValue().getId()).isEqualTo(7L);
        assertThat(patch.getValue().getConfigGroup()).isEqualTo("公众号通知");
        assertThat(patch.getValue().getConfigValue()).isNull();
    }
}
