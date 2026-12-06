package com.delta.product.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.annotation.OpLog;
import com.delta.common.domain.BatchIds;
import com.delta.common.domain.BatchResult;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.common.exception.BusinessException;
import com.delta.common.utils.ProductDetailMedia;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.product.entity.Category;
import com.delta.product.entity.Product;
import com.delta.product.entity.RecommendCategory;
import com.delta.product.service.CategoryService;
import com.delta.product.service.ProductService;
import com.delta.product.service.ProductSort;
import com.delta.product.service.RecommendationQuery;
import com.delta.product.service.RecommendCategoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.math.BigDecimal;

@RestController
@RequestMapping("/product")
@RequiredArgsConstructor
public class ProductController {
    private final ProductService productService;
    private final RecommendCategoryService recommendCategoryService;
    private final CategoryService categoryService;
    private final com.delta.product.service.ProductSkuService skus;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.delta.product.service.ProductAddonService addons;

    public record BatchStatusRequest(List<Long> ids, Integer status) {}
    public record BatchCategoryRequest(List<Long> ids, Long categoryId) {}
    public record BatchPriceRequest(List<Long> ids, String mode, BigDecimal value) {}
    public record BatchIdsRequest(List<Long> ids) {}

    @GetMapping("/list")
    public R<Page<Product>> list(PageQuery query,
                                  @RequestParam(value = "categoryId", required = false) Long categoryId,
                                  @RequestParam(value = "parentCategoryId", required = false) Long parentCategoryId,
                                  @RequestParam(value = "keyword", required = false) String keyword,
                                  @RequestParam(value = "status", required = false) Integer status,
                                  @RequestParam(value = "orderBy", defaultValue = "sort") String orderBy,
                                  @RequestParam(value = "orderDir", defaultValue = "asc") String orderDir) {
        Integer resolvedStatus = status;
        if (!isPrivilegedRequest()) {
            resolvedStatus = 1;
        }
        if (keyword != null && keyword.length() > 200) {
            throw new BusinessException(400, "商品搜索关键词过长");
        }
        LambdaQueryWrapper<Product> wrapper = new LambdaQueryWrapper<Product>()
                .eq(resolvedStatus != null, Product::getStatus, resolvedStatus);
        if (keyword != null && !keyword.isEmpty()) {
            // 搜索按字面量匹配，不将客户输入解释成 LIKE 通配符。
            String literal = keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_");
            wrapper.apply("name LIKE {0} ESCAPE '!'", "%" + literal + "%");
        }
        // 分类过滤：优先子分类精确匹配，否则按父分类查其下所有子分类商品
        if (categoryId != null) {
            wrapper.eq(Product::getCategoryId, categoryId);
        } else if (parentCategoryId != null) {
            List<Long> childIds = categoryService.list(new LambdaQueryWrapper<Category>()
                    .eq(Category::getParentId, parentCategoryId)
                    .select(Category::getId))
                    .stream().map(Category::getId).toList();
            if (childIds.isEmpty()) {
                // 父分类下无子分类，直接匹配父分类本身
                wrapper.eq(Product::getCategoryId, parentCategoryId);
            } else {
                // 包含父分类本身 + 所有子分类
                childIds = new java.util.ArrayList<>(childIds);
                childIds.add(parentCategoryId);
                wrapper.in(Product::getCategoryId, childIds);
            }
        }
        // 支持多排序
        ProductSort.apply(wrapper, orderBy, orderDir);
        var result=productService.page(new Page<>(query.getPageNum(), query.getPageSize()), wrapper);
        skus.applyPublishedPrices(result.getRecords());
        boolean staff = isPrivilegedRequest();
        result.getRecords().forEach(p -> {
            sanitizeCardMedia(p);
            com.delta.product.service.ProductSkuService.prepareResponse(p, false, staff);
        });
        return R.ok(result);
    }

    /** 热门推荐分类列表（用于首页 Tab：全部、护航专区推荐、热门推荐等） */
    @GetMapping("/recommend/categories")
    public R<List<RecommendCategory>> recommendCategories() {
        return R.ok(recommendCategoryService.listAll());
    }

    /** 热门推荐商品，categoryId 为空或不传则查全部推荐，否则只查该分类下的推荐 */
    @GetMapping("/recommend")
    public R<java.util.List<Product>> recommend(
            @RequestParam(value = "categoryId", required = false) Long categoryId,
            @RequestParam(value = "orderBy", defaultValue = "sort") String orderBy,
            @RequestParam(value = "orderDir", defaultValue = "asc") String orderDir) {
        var result = productService.list(RecommendationQuery.published(categoryId, orderBy, orderDir,
                RecommendationQuery.MAX_RESULTS));
        skus.applyPublishedPrices(result);
        result.forEach(p -> {
            sanitizeCardMedia(p);
            com.delta.product.service.ProductSkuService.prepareResponse(p, false, false);
        });
        return R.ok(result);
    }

    private static void sanitizeCardMedia(Product product) {
        product.setCardMedia(ProductDetailMedia.readOverride(product.getCardMedia()));
    }

    @GetMapping("/{id}")
    public R<Product> detail(@PathVariable Long id, jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store, private");
        Product product = productService.getById(id);
        if (product == null) {
            return R.fail("商品不存在");
        }
        if (!isPrivilegedRequest() && !Integer.valueOf(1).equals(product.getStatus())) {
            return R.fail("商品已下架");
        }
        sanitizeCardMedia(product);
        skus.applyPublishedPrices(List.of(product));
        if (addons != null && Integer.valueOf(1).equals(product.getStatus())) {
            product.setAddons(addons.published(id));
        }
        boolean staff = isPrivilegedRequest();
        if (staff) skus.applyAdminEffectiveSales(product);
        com.delta.product.service.ProductSkuService.prepareResponse(product, true, staff);
        return R.ok(product);
    }

    @OpLog(module = "product", operation = "新增商品")
    @PostMapping
    public R<Void> add(@RequestBody Product product) {
        productService.save(product);
        return R.ok();
    }

    @OpLog(module = "product", operation = "编辑商品")
    @PutMapping
    public R<Void> update(@RequestBody Product product) {
        productService.updateById(product);
        return R.ok();
    }

    @OpLog(module = "product", operation = "更新商品状态")
    @PutMapping("/{id}/status")
    public R<Void> updateStatus(@PathVariable Long id, @RequestParam("status") Integer status) {
        productService.updateStatus(id, status);
        return R.ok();
    }

    @OpLog(module = "product", operation = "删除商品")
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) { productService.removeById(id); return R.ok(); }

    @OpLog(module = "product", operation = "批量更新商品状态")
    @PostMapping("/batch/status")
    public R<BatchResult> batchStatus(@RequestBody BatchStatusRequest body) {
        List<Long> ids = BatchIds.normalize(body.ids(), 200);
        if (body.status() == null || (body.status() != 0 && body.status() != 1))
            throw new BusinessException(400, "商品状态无效");
        return R.ok(BatchResult.success(productService.updateStatusBatch(ids, body.status())));
    }

    @OpLog(module = "product", operation = "批量调整商品分类")
    @PostMapping("/batch/category")
    public R<BatchResult> batchCategory(@RequestBody BatchCategoryRequest body) {
        List<Long> ids = BatchIds.normalize(body.ids(), 200);
        if (body.categoryId() == null) {
            throw new BusinessException(400, "商品分类不存在");
        }
        Category category = categoryService.getById(body.categoryId());
        if (category == null) throw new BusinessException(400, "商品分类不存在");
        if (!Integer.valueOf(1).equals(category.getStatus())) {
            throw new BusinessException(409, "所选分类已停用，请启用后再批量调整");
        }
        return R.ok(BatchResult.success(productService.updateCategoryBatch(ids, body.categoryId())));
    }

    @OpLog(module = "product", operation = "批量调整商品价格")
    @PostMapping("/batch/price")
    public R<BatchResult> batchPrice(@RequestBody BatchPriceRequest body) {
        List<Long> ids = BatchIds.normalize(body.ids(), 200);
        return R.ok(BatchResult.success(productService.adjustPriceBatch(ids, body.mode(), body.value())));
    }

    @OpLog(module = "product", operation = "批量复制商品为草稿")
    @PostMapping("/batch/copy")
    public R<BatchResult> batchCopy(@RequestBody BatchIdsRequest body) {
        List<Long> ids = BatchIds.normalize(body.ids(), 50);
        return R.ok(BatchResult.success(productService.copyAsDrafts(ids)));
    }

    @OpLog(module = "product", operation = "批量删除商品")
    @PostMapping("/batch/delete")
    public R<BatchResult> batchDelete(@RequestBody BatchIdsRequest body) {
        List<Long> ids = BatchIds.normalize(body.ids(), 200);
        return R.ok(BatchResult.success(productService.deleteBatch(ids)));
    }

    private boolean isPrivilegedRequest() {
        try {
            String role = SecurityUtils.getRole();
            return "ADMIN".equalsIgnoreCase(role) || "CS".equalsIgnoreCase(role);
        } catch (Exception ignored) {
            return false;
        }
    }
}
