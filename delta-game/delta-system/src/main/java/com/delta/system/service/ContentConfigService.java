package com.delta.system.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.delta.system.entity.ContentConfig;
import com.delta.common.exception.BusinessException;

public interface ContentConfigService extends IService<ContentConfig> {
    void updateWithMedia(ContentConfig value);
    void deleteWithMedia(Long id);
    static ContentConfig normalize(ContentConfig source, boolean editing) {
        if (source == null) throw new BusinessException(400, "内容配置不能为空");
        String key = source.getConfigKey() == null ? "" : source.getConfigKey().trim().toLowerCase(java.util.Locale.ROOT);
        if (!key.matches("[a-z][a-z0-9_-]{0,127}"))
            throw new BusinessException(400, "内容键须以小写字母开头，仅包含小写字母、数字、下划线或短横线");
        String value = source.getConfigValue() == null ? "" : source.getConfigValue().trim();
        if (value.isEmpty()) throw new BusinessException(400, "页面内容不能为空");
        if (value.length() > 1000000) throw new BusinessException(400, "页面内容不能超过 100 万个字符");
        String remark = source.getRemark() == null ? "" : source.getRemark().trim();
        if (remark.length() > 255) throw new BusinessException(400, "备注不能超过 255 个字符");
        ContentConfig normalized = new ContentConfig();
        normalized.setId(editing ? source.getId() : null);
        normalized.setConfigKey(key);
        normalized.setConfigValue(value);
        normalized.setRemark(remark);
        return normalized;
    }
}
