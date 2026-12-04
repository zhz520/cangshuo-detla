package com.delta.system.service.impl;

import com.delta.common.file.service.PublicImageEvents;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.delta.system.entity.Banner;
import com.delta.system.mapper.BannerMapper;
import com.delta.system.service.BannerService;
import org.springframework.stereotype.Service;

@Service
@lombok.RequiredArgsConstructor
public class BannerServiceImpl extends ServiceImpl<BannerMapper, Banner> implements BannerService {
    private final ApplicationEventPublisher mediaEvents;

    @Override
    @Transactional
    public void updateWithMedia(Banner banner) {
        var before = image(getById(banner.getId()));
        if (updateById(banner) && !before.isEmpty())
            PublicImageEvents.detached(mediaEvents, before, image(getById(banner.getId())));
    }

    @Override
    @Transactional
    public void deleteWithMedia(Long id) {
        var before = image(getById(id));
        if (removeById(id)) PublicImageEvents.detached(mediaEvents, before, java.util.List.of());
    }

    private static java.util.List<String> image(Banner row) {
        return row == null ? java.util.List.of() : PublicImageEvents.fields(row.getImageUrl());
    }
}
