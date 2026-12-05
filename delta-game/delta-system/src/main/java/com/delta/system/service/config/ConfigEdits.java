package com.delta.system.service.config;

import com.delta.common.exception.BusinessException;
import com.delta.system.entity.SysConfig;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.time.LocalDateTime;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Resolve the persisted key before validation: submitted keys/metadata are not authoritative. */
@RequiredArgsConstructor
public final class ConfigEdits {
    private final SysConfigService sysConfigService;

    /** 先用整批拟写值检查登录入口，再逐项按实际配置键保存；事务由调用方管理。 */
    public boolean applyBatch(List<SysConfig> submitted) {
        if (submitted == null || submitted.size() > 200) return false;
        validateCombined(submitted);
        submitted.forEach(this::apply);
        return true;
    }

    /** 通用编辑器不接受专用配置；密钥占位符或空值不覆盖已保存的密钥。 */
    public void apply(SysConfig submitted) {
        if (submitted == null) throw new BusinessException(400, "配置项不能为空");
        SysConfig old = submitted.getId() == null ? null : sysConfigService.getById(submitted.getId());
        if (submitted.getId() != null && old == null) throw new BusinessException(404, "配置项不存在");

        String key = old == null ? submitted.getConfigKey() : old.getConfigKey();
        var field = BuiltinConfigCatalog.field(key);
        if (field == null || !field.editable()) throw new BusinessException(409, "此项不由通用配置维护");
        boolean staleKey = old != null && submitted.getConfigKey() != null && !key.equals(submitted.getConfigKey());
        if (old == null && sysConfigService.exists(new LambdaQueryWrapper<SysConfig>().eq(SysConfig::getConfigKey,key)))
            throw new BusinessException(409, "配置项已变化，请重新读取");
        if (old == null && "settlement.commission_rate".equals(key))
            throw new BusinessException(409, "请先完成未结订单费率快照检查和独立配置迁移");
        String value = submitted.getConfigValue();
        if (value == null || (field.secret() && (ConfigValueRules.MASK.equals(value) || value.isBlank()))) {
            if (staleKey) throw new BusinessException(409, "配置项已变化，请重新读取");
            return;
        }
        if ("boolean".equals(field.type()) && !java.util.Set.of("true","false").contains(value))
            throw new BusinessException(400, "配置开关无效");
        var update = old == null ? field.metadata() : new SysConfig();
        update.setConfigValue(InstanceWebUrls.protectedKey(key) ? sysConfigService.currentWebUrls().forSave(key, value)
                : ConfigValueRules.normalize(key, value));
        // Validate against the persisted field first; never apply a mismatched key.
        if (staleKey) throw new BusinessException(409, "配置项已变化，请重新读取");
        if (old == null) {
            update.setCreatedAt(LocalDateTime.now()); update.setUpdatedAt(update.getCreatedAt());
            if (!sysConfigService.save(update)) throw new BusinessException(409, "配置未保存，请重新读取");
            sysConfigService.evictCache(key);
        } else {
            update.setId(old.getId());
            if (!sysConfigService.updateById(update)) throw new BusinessException(409, "配置未保存，请重新读取");
        }
    }

    /** Prevent save operations that would leave every web login entry unreachable. */
    private void validateCombined(List<SysConfig> submitted) {
        Map<String, String> values = new HashMap<>();
        var loginKeys = List.of("auth.phone.enabled","auth.password.enabled","auth.primary_method",
                "auth.wechat.enabled","wechat.official.app_id","wechat.official.app_secret");
        for (SysConfig row : sysConfigService.list(new LambdaQueryWrapper<SysConfig>()
                .select(SysConfig::getConfigKey,SysConfig::getConfigValue).in(SysConfig::getConfigKey,loginKeys)))
            values.put(row.getConfigKey(), row.getConfigValue());
        for (SysConfig row : submitted) {
            if (row == null || row.getConfigValue() == null) continue;
            if (row.getId() == null) {
                if (row.getConfigKey() != null) values.put(row.getConfigKey(), row.getConfigValue());
                continue;
            }
            SysConfig old = sysConfigService.getById(row.getId());
            if (old != null) values.put(old.getConfigKey(), row.getConfigValue());
        }
        boolean phone = "true".equalsIgnoreCase(values.getOrDefault("auth.phone.enabled", "true"));
        boolean password = "true".equalsIgnoreCase(values.getOrDefault("auth.password.enabled", "true"));
        String appId = values.getOrDefault("wechat.official.app_id", "");
        String appSecret = values.getOrDefault("wechat.official.app_secret", "");
        if (ConfigValueRules.MASK.equals(appSecret)) appSecret = sysConfigService.getConfigValue("wechat.official.app_secret", "");
        boolean wechat = "true".equalsIgnoreCase(values.getOrDefault("auth.wechat.enabled", "false"))
                && !appId.isBlank() && !appSecret.isBlank();
        if (!phone && !password && !wechat)
            throw new BusinessException(400, "至少保留一种可用的网页登录方式，并先完成公众号配置后再关闭手机与密码登录");
        if ("WECHAT".equalsIgnoreCase(values.getOrDefault("auth.primary_method", "PHONE")) && !wechat && !phone)
            throw new BusinessException(400, "微信凭据未配置。请保留手机验证码登录作为兜底");
    }
}
