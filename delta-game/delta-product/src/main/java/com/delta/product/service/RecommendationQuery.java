package com.delta.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.product.entity.Product;

/** Both the full recommendation endpoint and the home preview read this same ordered window. */
public final class RecommendationQuery {
    public static final int MAX_RESULTS = 20;

    private RecommendationQuery() {}

    public static LambdaQueryWrapper<Product> published(Long categoryId, String orderBy, String orderDir, int limit) {
        if (limit < 1 || limit > MAX_RESULTS) throw new IllegalArgumentException("Invalid recommendation limit");
        var query = new LambdaQueryWrapper<Product>().eq(Product::getStatus, 1).eq(Product::getIsRecommend, 1)
                .eq(categoryId != null, Product::getRecommendCategoryId, categoryId);
        ProductSort.apply(query, orderBy, orderDir);
        return query.last("LIMIT " + limit);
    }
}
