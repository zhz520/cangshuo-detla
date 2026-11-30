package com.delta.product.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.delta.product.dto.PublicCategorySummary;
import com.delta.product.entity.Category;
import com.delta.product.mapper.CategoryMapper;
import com.delta.product.service.CategoryService;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class CategoryServiceImpl extends ServiceImpl<CategoryMapper, Category> implements CategoryService {
    @Override
    public List<PublicCategorySummary> listPublicRoots() {
        return baseMapper.selectPublicRoots();
    }
}
