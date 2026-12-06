package com.delta.system.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.annotation.OpLog;
import com.delta.common.domain.R;
import com.delta.common.exception.BusinessException;
import com.delta.system.entity.ContentConfig;
import com.delta.system.service.ContentConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/system/content")
@RequiredArgsConstructor
public class ContentConfigController {
    private final ContentConfigService contentConfigService;

    @GetMapping("/list")
    public R<List<ContentConfig>> list() {
        return R.ok(contentConfigService.list().stream()
                .filter(c -> !com.delta.system.service.impl.RechargePackageEffectCodec.EFFECTS_CONTENT_KEY.equals(c.getConfigKey()))
                .toList());
    }

    @GetMapping("/key/{key}")
    public R<ContentConfig> getByKey(@PathVariable String key) {
        return R.ok(contentConfigService.getOne(
                new LambdaQueryWrapper<ContentConfig>().eq(ContentConfig::getConfigKey, key)));
    }

    @OpLog(module = "system", operation = "新增内容配置")
    @PostMapping
    public R<Void> add(@RequestBody ContentConfig config) {
        ContentConfig normalized = ContentConfigService.normalize(config, false);
        long duplicate = contentConfigService.count(new LambdaQueryWrapper<ContentConfig>()
                .eq(ContentConfig::getConfigKey, normalized.getConfigKey()));
        if (duplicate > 0) throw new BusinessException(409, "该内容键已存在");
        contentConfigService.save(normalized);
        return R.ok();
    }

    /** 内容键是公开查询标识，创建后不可改；更新成功时通知媒体层旧引用可能已解除。 */
    @OpLog(module = "system", operation = "编辑内容配置")
    @PutMapping
    public R<Void> update(@RequestBody ContentConfig config) {
        contentConfigService.updateWithMedia(config);
        return R.ok();
    }

    @OpLog(module = "system", operation = "删除内容配置")
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        contentConfigService.deleteWithMedia(id);
        return R.ok();
    }


}
