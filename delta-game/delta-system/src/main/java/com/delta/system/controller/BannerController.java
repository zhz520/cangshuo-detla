package com.delta.system.controller;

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

    /** 轮播图替换成功后发布新旧图片引用；提交后由媒体层判断旧素材能否回收。 */
    @OpLog(module = "system", operation = "编辑轮播图")
    @PutMapping
    public R<Void> update(@RequestBody Banner banner) {
        bannerService.updateWithMedia(banner);
        return R.ok();
    }

    @OpLog(module = "system", operation = "删除轮播图")
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        bannerService.deleteWithMedia(id);
        return R.ok();
    }


}
