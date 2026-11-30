package com.delta.system.service.config;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.system.entity.SysConfig;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;

import java.time.LocalDateTime;

@RequiredArgsConstructor
final class MissingConfigDefaults {
    private final SysConfigService sysConfigService;

    void ensure(String key, String name, String value, String valueType, String group, String remark) {
        boolean exists = sysConfigService.exists(new LambdaQueryWrapper<SysConfig>()
                .eq(SysConfig::getConfigKey, key));
        if (exists) return;
        SysConfig config = new SysConfig();
        config.setConfigKey(key);
        config.setConfigName(name);
        config.setConfigValue(value);
        config.setValueType(valueType);
        config.setConfigGroup(group);
        config.setRemark(remark);
        config.setCreatedAt(LocalDateTime.now());
        config.setUpdatedAt(LocalDateTime.now());
        sysConfigService.save(config);
    }
}
