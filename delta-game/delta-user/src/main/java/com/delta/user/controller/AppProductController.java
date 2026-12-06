package com.delta.user.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.common.utils.ProductDetailMedia;
import com.delta.product.entity.Category;
import com.delta.product.entity.Product;
import com.delta.product.service.CategoryService;
import com.delta.product.service.ProductService;
import com.delta.product.service.ProductSort;
import com.delta.system.service.PublicSiteSettings;
import com.delta.system.service.SysConfigService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户端商品详情（含评价概要）
 */
@RestController
@RequestMapping("/app/product")
@RequiredArgsConstructor
public class AppProductController {
    private final ProductService productService;
    private final CategoryService categoryService;
    private final SysConfigService sysConfigService;
    private final com.delta.product.service.ProductSkuService skus;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.delta.product.service.ProductAddonService addons;

    /**
     * 商品列表（支持分类筛选、排序、分页）
     */
    @GetMapping("/list")
    public R<Page<Product>> list(PageQuery query,
                                 @RequestParam(value = "categoryId", required = false) Long categoryId,
                                 @RequestParam(value = "sort", defaultValue = "default") String sort,
                                 @RequestParam(value = "orderDir", defaultValue = "asc") String orderDir) {
        LambdaQueryWrapper<Product> w = new LambdaQueryWrapper<Product>()
                .eq(Product::getStatus, 1)
                .eq(categoryId != null, Product::getCategoryId, categoryId);
        ProductSort.apply(w, sort, orderDir);
        var page = productService.page(new Page<>(query.getPageNum(), query.getPageSize()), w);
        skus.applyPublishedPrices(page.getRecords());
        page.getRecords().forEach(p -> {
            p.setCardMedia(ProductDetailMedia.readOverride(p.getCardMedia()));
            com.delta.product.service.ProductSkuService.prepareResponse(p, false, false);
        });
        return R.ok(page);
    }

    @GetMapping("/{id}")
    public R<AppProductDetailVO> detail(@PathVariable Long id, jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store, private");
        AppProductDetailVO vo = new AppProductDetailVO();
        Product product = productService.getById(id);
        if (product == null || !Integer.valueOf(1).equals(product.getStatus())) {
            return R.fail("商品不存在");
        }
        product.setDetailMedia(ProductDetailMedia.readOverride(product.getDetailMedia()));
        product.setCardMedia(ProductDetailMedia.readOverride(product.getCardMedia()));
        skus.applyPublishedPrices(java.util.List.of(product));
        if (addons != null) {
            product.setAddons(addons.published(id));
        }
        com.delta.product.service.ProductSkuService.prepareResponse(product, true, false);
        vo.setProduct(product);
        vo.setDetailMediaDefault(PublicSiteSettings.readProductDetailMedia(sysConfigService));

        // 所属分类名称
        if (product.getCategoryId() != null) {
            Category category = categoryService.getById(product.getCategoryId());
            if (category != null) {
                vo.setCategoryName(category.getName());
            }
        }
        return R.ok(vo);
    }

    @Data
    public static class AppProductDetailVO {
        private Product product;
        private String categoryName;
        private String detailMediaDefault;
    }
}
