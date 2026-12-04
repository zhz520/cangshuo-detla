package com.delta.product.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.delta.product.dto.PublicCategorySummary;
import com.delta.product.entity.Category;

import java.util.List;

public interface CategoryService extends IService<Category> {
    List<PublicCategorySummary> listPublicRoots();

    void updateWithMedia(Category value);
    void deleteWithMedia(Long id);
}
