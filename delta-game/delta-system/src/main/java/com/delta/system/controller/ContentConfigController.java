package com.delta.system.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.annotation.OpLog;
import com.delta.common.domain.R;
import com.delta.common.exception.BusinessException;
import com.delta.system.entity.ContentConfig;
import com.delta.system.service.ContentConfigService;

import static com.delta.system.service.impl.RechargePackageEffectCodec.EFFECTS_CONTENT_KEY;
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
                .filter(c -> !isInternal(c.getConfigKey()))
                .toList());
    }

    @GetMapping("/key/{key}")
    public R<ContentConfig> getByKey(@PathVariable String key) {
        if (isInternal(key)) return R.ok(null);
        ContentConfig row = contentConfigService.getOne(
                new LambdaQueryWrapper<ContentConfig>().eq(ContentConfig::getConfigKey, key));
        return R.ok(row != null && isInternal(row.getConfigKey()) ? null : row);
    }

    @OpLog(module = "system", operation = "新增内容配置")
    @PostMapping
    public R<Void> add(@RequestBody ContentConfig config) {
        ContentConfig normalized = ContentConfigService.normalize(config, false);
        requireEditable(normalized.getConfigKey());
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
        if (config != null) {
            requireEditable(config.getConfigKey());
            requireEditableId(config.getId());
        }
        contentConfigService.updateWithMedia(config);
        return R.ok();
    }

    @OpLog(module = "system", operation = "删除内容配置")
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        requireEditableId(id);
        contentConfigService.deleteWithMedia(id);
        return R.ok();
    }

    private static final String PLAYER_LEVEL_ICONS_KEY = "player_level_icons";

    private static boolean isInternal(String key) {
        if (key == null) return false;
        String trimmed = key.trim();
        return EFFECTS_CONTENT_KEY.equalsIgnoreCase(trimmed) || PLAYER_LEVEL_ICONS_KEY.equalsIgnoreCase(trimmed);
    }

    private static void requireEditable(String key) {
        if (isInternal(key)) throw new BusinessException(404, "内容配置不存在");
    }

    private void requireEditableId(Long id) {
        if (id == null) return;
        ContentConfig existing = contentConfigService.getById(id);
        if (existing != null) requireEditable(existing.getConfigKey());
    }
}
