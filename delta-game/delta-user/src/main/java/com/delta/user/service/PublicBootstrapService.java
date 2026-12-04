package com.delta.user.service;

import com.delta.product.entity.Product;
import com.delta.product.service.CategoryService;
import com.delta.product.service.ProductService;
import com.delta.product.service.ProductSkuService;
import com.delta.product.service.RecommendationQuery;
import com.delta.system.service.BannerService;
import com.delta.system.service.PublicSiteSettings;
import com.delta.system.service.SysConfigService;
import com.delta.user.dto.PublicBootstrap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 聚合访客首页所需配置、商品和轮播；使用当前解析出的租户并限制公开字段。 */
@Service
@RequiredArgsConstructor
public class PublicBootstrapService {
    private final SysConfigService configs;
    private final BannerService banners;
    private final CategoryService categories;
    private final ProductService products;
    private final ProductSkuService skus;

    /** One request, one tenant-routed connection. Do not retain this price-bearing snapshot. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PublicBootstrap read() {
        var site = PublicSiteSettings.read(configs);
        var slides = banners.listActive().stream().map(PublicBootstrap.BannerCard::from).toList();
        var roots = categories.listPublicRoots();
        var window = products.list(RecommendationQuery.published(null, "sort", "asc", RecommendationQuery.MAX_RESULTS)
                .select(Product::getId, Product::getName, Product::getSubtitle, Product::getCoverImage, Product::getPrice, Product::getCardMedia,
                        Product::getSalesCount, Product::getVirtualSales, Product::getShowSales,
                        Product::getPriceHikeEnabled, Product::getPriceHikeStepSales, Product::getPriceHikeAmount,
                        Product::getPriceHikeCap));
        skus.applyPublishedPrices(window);
        return new PublicBootstrap(site, slides, roots, window.stream().map(PublicBootstrap.ProductCard::from).toList());
    }
}
