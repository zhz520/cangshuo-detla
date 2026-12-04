package com.delta.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.IService;
import com.delta.system.entity.Banner;

import java.time.LocalDateTime;
import java.util.List;

public interface BannerService extends IService<Banner> {
    default List<Banner> listActive() {
        LocalDateTime now = LocalDateTime.now();
        return list(new LambdaQueryWrapper<Banner>()
                .eq(Banner::getStatus, 1)
                .and(w -> w.isNull(Banner::getStartTime).or().le(Banner::getStartTime, now))
                .and(w -> w.isNull(Banner::getEndTime).or().ge(Banner::getEndTime, now))
                .orderByAsc(Banner::getSortOrder));
    }

    void updateWithMedia(Banner value);
    void deleteWithMedia(Long id);
}
