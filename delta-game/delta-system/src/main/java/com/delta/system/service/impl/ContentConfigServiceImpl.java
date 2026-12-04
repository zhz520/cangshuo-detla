package com.delta.system.service.impl;

import com.delta.common.file.service.PublicImageEvents;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;
import com.delta.common.exception.BusinessException;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.delta.system.entity.ContentConfig;
import com.delta.system.mapper.ContentConfigMapper;
import com.delta.system.service.ContentConfigService;
import org.springframework.stereotype.Service;

@Service
@lombok.RequiredArgsConstructor
public class ContentConfigServiceImpl extends ServiceImpl<ContentConfigMapper, ContentConfig> implements ContentConfigService {
    private final ApplicationEventPublisher mediaEvents;

    @Override
    @Transactional
    public void updateWithMedia(ContentConfig config) {
        if (config == null || config.getId() == null || config.getId() <= 0)
            throw new BusinessException(400, "内容配置 ID 无效");
        ContentConfig existing = getById(config.getId());
        if (existing == null) throw new BusinessException(404, "内容配置不存在");
        ContentConfig normalized = ContentConfigService.normalize(config, true);
        if (!existing.getConfigKey().equals(normalized.getConfigKey()))
            throw new BusinessException(400, "内容键创建后不能修改");
        normalized.setCreatedAt(null);
        var before = image(getById(normalized.getId()));
        if (updateById(normalized) && !before.isEmpty())
            PublicImageEvents.detached(mediaEvents, before, image(getById(normalized.getId())));
    }

    @Override
    @Transactional
    public void deleteWithMedia(Long id) {
        var before = image(getById(id));
        if (!removeById(id)) throw new BusinessException(404, "内容配置不存在");
        PublicImageEvents.detached(mediaEvents, before, java.util.List.of());
    }

    private static java.util.List<String> image(ContentConfig row) {
        return row == null ? java.util.List.of() : PublicImageEvents.fields(row.getConfigValue());
    }
}
