package com.delta.system.service.config;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.system.entity.SysConfig;
import com.delta.system.service.SysConfigService;
import com.delta.system.support.SysConfigMetadataRepair;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Objects;

/** The generic admin editor sees neither dedicated-service settings nor stored secret values. */
@Slf4j
public final class AdminConfigProjection {
    private AdminConfigProjection() {}

    public static List<SysConfig> read(SysConfigService configs) {
        return configs.list(new LambdaQueryWrapper<SysConfig>().orderByAsc(SysConfig::getId)).stream()
                .filter(row -> !ConfigValueRules.dedicated(row.getConfigKey()))
                .map(row -> project(configs, row))
                .toList();
    }

    private static SysConfig project(SysConfigService configs, SysConfig row) {
        String key = row.getConfigKey();
        String value = row.getConfigValue();
        var view = new SysConfig();
        view.setId(row.getId());
        view.setConfigKey(key);
        view.setConfigValue(ConfigValueRules.secret(key) && value != null && !value.isBlank()
                ? ConfigValueRules.MASK : value);
        view.setValueType(row.getValueType());
        view.setCreatedAt(row.getCreatedAt());
        view.setUpdatedAt(row.getUpdatedAt());
        view.setConfigName(SysConfigMetadataRepair.name(key, row.getConfigName()));
        view.setConfigGroup(SysConfigMetadataRepair.group(key, row.getConfigGroup()));
        view.setRemark(SysConfigMetadataRepair.remark(key, row.getRemark()));
        persistMetadataChanges(configs, row, view);
        return view;
    }

    private static void persistMetadataChanges(SysConfigService configs, SysConfig row, SysConfig view) {
        boolean name = !Objects.equals(row.getConfigName(), view.getConfigName());
        boolean group = !Objects.equals(row.getConfigGroup(), view.getConfigGroup());
        boolean remark = !Objects.equals(row.getRemark(), view.getRemark());
        if (!name && !group && !remark) return;

        // Never pass the masked response (or the original value) as the persistence patch.
        var patch = new SysConfig();
        patch.setId(row.getId());
        if (name) patch.setConfigName(view.getConfigName());
        if (group) patch.setConfigGroup(view.getConfigGroup());
        if (remark) patch.setRemark(view.getRemark());
        try {
            configs.updateById(patch);
            log.warn("Repaired system config metadata: id={}", row.getId());
        } catch (Exception error) {
            log.warn("Failed to persist repaired system config metadata: id={} errorType={}",
                    row.getId(), error.getClass().getSimpleName());
        }
    }
}
