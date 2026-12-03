package com.delta.system.controller;

import com.delta.common.file.service.PublicImageEvents;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.annotation.OpLog;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.system.entity.Banner;
import com.delta.system.service.BannerService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/system/banner")
@RequiredArgsConstructor
public class BannerController {
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher mediaEvents;

    private final BannerService bannerService;

    @GetMapping("/list")
    public R<Page<Banner>> list(PageQuery query) {
        LambdaQueryWrapper<Banner> wrapper = new LambdaQueryWrapper<Banner>().orderByAsc(Banner::getSortOrder);
        return R.ok(bannerService.page(new Page<>(query.getPageNum(), query.getPageSize()), wrapper));
    }

    @GetMapping("/active")
    public R<List<Banner>> active() {
        return R.ok(bannerService.listActive());
    }

    @OpLog(module = "system", operation = "新增轮播图")
    @PostMapping
    public R<Void> add(@RequestBody Banner banner) { bannerService.save(banner); return R.ok(); }

    @OpLog(module = "system", operation = "编辑轮播图")
    @org.springframework.transaction.annotation.Transactional
    @PutMapping
    public R<Void> update(@RequestBody Banner banner) {
        var before = image(bannerService.getById(banner.getId()));
        if (bannerService.updateById(banner) && !before.isEmpty())
            PublicImageEvents.detached(mediaEvents, before, image(bannerService.getById(banner.getId())));
        return R.ok();
    }

    @OpLog(module = "system", operation = "删除轮播图")
    @org.springframework.transaction.annotation.Transactional
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        var before = image(bannerService.getById(id));
        if (bannerService.removeById(id)) PublicImageEvents.detached(mediaEvents, before, java.util.List.of());
        return R.ok();
    }

    private static java.util.List<String> image(Banner row) {
        return row == null ? java.util.List.of() : PublicImageEvents.fields(row.getImageUrl());
    }

}
