package com.delta.product.service.impl;

import com.delta.common.file.service.PublicImageEvents;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Transactional;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.delta.product.dto.PublicCategorySummary;
import com.delta.product.entity.Category;
import com.delta.product.mapper.CategoryMapper;
import com.delta.product.service.CategoryService;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@lombok.RequiredArgsConstructor
public class CategoryServiceImpl extends ServiceImpl<CategoryMapper, Category> implements CategoryService {
    @Override
    public List<PublicCategorySummary> listPublicRoots() {
        return baseMapper.selectPublicRoots();
    }

    private final ApplicationEventPublisher mediaEvents;

    @Override
    @Transactional
    public void updateWithMedia(Category cat) {
        if (cat.getId() == null) throw new com.delta.common.exception.BusinessException(400, "请选择分类");
        // An omitted property preserves the old radius; explicit null restores proportional corners.
        var before = cat.getIcon() == null ? java.util.List.<String>of() : image(getById(cat.getId()));
        boolean updated = cat.isIconRadiusSupplied() && cat.getIconRadius() == null
                ? update(cat, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Category>()
                        .eq(Category::getId, cat.getId()).set(Category::getIconRadius, null))
                : updateById(cat);
        if (!updated) throw new com.delta.common.exception.BusinessException(404, "分类不存在");
        if (!before.isEmpty()) PublicImageEvents.detached(mediaEvents, before, image(getById(cat.getId())));
    }

    @Override
    @Transactional
    public void deleteWithMedia(Long id) {
        var before = image(getById(id));
        if (removeById(id)) PublicImageEvents.detached(mediaEvents, before, java.util.List.of());
    }

    private static java.util.List<String> image(Category row) {
        return row == null ? java.util.List.of() : PublicImageEvents.fields(row.getIcon());
    }
}
