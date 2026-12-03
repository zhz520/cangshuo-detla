package com.delta.product.controller;

import com.delta.common.file.service.PublicImageEvents;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.domain.R;
import com.delta.product.entity.Category;
import com.delta.product.service.CategoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/product/category")
@RequiredArgsConstructor
public class CategoryController {
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher mediaEvents;

    private final CategoryService categoryService;

    @GetMapping("/tree")
    public R<List<Category>> tree() {
        List<Category> all = categoryService.list(new LambdaQueryWrapper<Category>()
                .eq(Category::getStatus, 1)
                .orderByAsc(Category::getSortOrder));
        List<Category> parents = all.stream().filter(c -> c.getParentId() == null || c.getParentId() == 0).collect(Collectors.toList());
        Map<Long, List<Category>> childMap = all.stream().filter(c -> c.getParentId() != null && c.getParentId() > 0)
                .collect(Collectors.groupingBy(Category::getParentId));
        for (Category p : parents) {
            p.setChildren(childMap.getOrDefault(p.getId(), Collections.emptyList()));
        }
        return R.ok(parents);
    }

    @GetMapping("/list")
    public R<List<Category>> list() {
        return R.ok(categoryService.list(new LambdaQueryWrapper<Category>()
                .eq(Category::getStatus, 1).orderByAsc(Category::getSortOrder)));
    }

    @GetMapping("/all")
    public R<List<Category>> all() {
        return R.ok(categoryService.list(new LambdaQueryWrapper<Category>().orderByAsc(Category::getSortOrder)));
    }

    @PostMapping
    public R<Void> add(@RequestBody Category cat) { normalize(cat); categoryService.save(cat); return R.ok(); }

    @org.springframework.transaction.annotation.Transactional
    @PutMapping
    public R<Void> update(@RequestBody Category cat) {
        normalize(cat);
        if (cat.getId() == null) throw new com.delta.common.exception.BusinessException(400, "请选择分类");
        // An omitted property preserves the old radius; explicit null restores proportional corners.
        var before = cat.getIcon() == null ? java.util.List.<String>of() : image(categoryService.getById(cat.getId()));
        boolean updated = cat.isIconRadiusSupplied() && cat.getIconRadius() == null
                ? categoryService.update(cat, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Category>()
                        .eq(Category::getId, cat.getId()).set(Category::getIconRadius, null))
                : categoryService.updateById(cat);
        if (!updated) throw new com.delta.common.exception.BusinessException(404, "分类不存在");
        if (!before.isEmpty()) PublicImageEvents.detached(mediaEvents, before, image(categoryService.getById(cat.getId())));
        return R.ok();
    }

    @org.springframework.transaction.annotation.Transactional
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        var before = image(categoryService.getById(id));
        if (categoryService.removeById(id)) PublicImageEvents.detached(mediaEvents, before, java.util.List.of());
        return R.ok();
    }

    private static java.util.List<String> image(Category row) {
        return row == null ? java.util.List.of() : PublicImageEvents.fields(row.getIcon());
    }

    private void normalize(Category cat) {
        if (cat.getIconRadius() != null && (cat.getIconRadius() < 0 || cat.getIconRadius() > 50))
            throw new com.delta.common.exception.BusinessException(400, "图标圆角须为 0 至 50 px");
        if (cat.getIcon() == null) return;
        String icon = cat.getIcon().trim();
        if (icon.length() > 500) throw new com.delta.common.exception.BusinessException(400, "分类图标地址过长");
        cat.setIcon(icon);
    }
}
