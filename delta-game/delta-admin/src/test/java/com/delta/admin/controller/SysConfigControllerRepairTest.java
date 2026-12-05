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

    @Test void emptyOrWrongMetadataDoesNotHideSettingsAndReadingNeverChangesRows() {
        var service = store();
        var broken = new SysConfig();
        broken.setId(7L);
        broken.setConfigKey("display.product_card_media");
        broken.setConfigGroup("基础配置");
        broken.setConfigValue("{\"mode\":\"contain\"}");
        doReturn(List.of(broken)).when(service).list(org.mockito.ArgumentMatchers.
                <com.baomidou.mybatisplus.core.conditions.Wrapper<SysConfig>>any());
        var returned = new SysConfigController(service).list().getData().stream()
                .filter(row -> row.getConfigKey().equals(broken.getConfigKey())).findFirst().orElseThrow();
        assertThat(returned.getConfigGroup()).isEqualTo("前台展示");
        assertThat(returned.getValueType()).isEqualTo("detail-media");
        assertThat(returned.getConfigName()).isNotBlank();
        assertThat(returned.getConfigValue()).isEqualTo(broken.getConfigValue());
        verify(service, org.mockito.Mockito.never()).updateById(any(SysConfig.class));
        verify(service, org.mockito.Mockito.never()).save(any(SysConfig.class));
    }
}
