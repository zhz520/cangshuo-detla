package com.delta.system.service.config;

import com.delta.common.exception.BusinessException;
import com.delta.system.entity.SysConfig;
import com.delta.system.service.RewardGrabRulesService;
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
        SysConfig old = submitted.getId() == null ? null : sysConfigService.getById(submitted.getId());
        if (old == null) throw new BusinessException(404, "配置项不存在");

        String key = old.getConfigKey();
        if (ConfigValueRules.dedicated(key)) throw new BusinessException(409, "该配置已迁移至专用服务页面");
        if (key != null && key.startsWith("email.notifications.")) {
            throw new BusinessException(409, "邮件通知配置请使用专用设置页面保存");
        }
        if (RewardGrabRulesService.KEY.equals(key)) return; // Edited only through its dedicated service.

        String value = submitted.getConfigValue();
        if (value == null || (ConfigValueRules.secret(key) && (ConfigValueRules.MASK.equals(value) || value.isBlank()))) {
            return;
        }
        var update = new SysConfig();
        update.setId(old.getId());
        update.setConfigValue(InstanceWebUrls.protectedKey(key) ? sysConfigService.currentWebUrls().forSave(key, value)
                : ConfigValueRules.normalize(key, value));
        sysConfigService.updateById(update);
    }

    /** Prevent save operations that would leave every web login entry unreachable. */
    private void validateCombined(List<SysConfig> submitted) {
        Map<String, String> values = new HashMap<>();
        for (SysConfig row : sysConfigService.list()) values.put(row.getConfigKey(), row.getConfigValue());
        for (SysConfig row : submitted) {
            if (row == null || row.getId() == null || row.getConfigValue() == null) continue;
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
