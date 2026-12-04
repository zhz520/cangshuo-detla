package com.delta.product.service.impl;

import com.delta.common.file.service.PublicImageEvents;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.delta.common.utils.ImageListUtils;
import com.delta.common.utils.ProductDetailMedia;
import com.delta.common.exception.BusinessException;
import com.delta.product.entity.Product;
import com.delta.product.enums.ProductLimitTypeEnum;
import com.delta.product.mapper.ProductMapper;
import com.delta.product.service.ProductService;
import com.delta.product.service.ProductNotice;
import com.delta.product.service.ProductRules;
import org.springframework.jdbc.core.JdbcTemplate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Set;

/** 维护后台商品状态、价格与分类；批量改价、草稿复制和删除保留各自业务约束。 */
@Service
@RequiredArgsConstructor
public class ProductServiceImpl extends ServiceImpl<ProductMapper, Product> implements ProductService {
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher mediaEvents;

    private final JdbcTemplate jdbc;

    @Override
    public boolean save(Product product) {
        validateRules(product, null);
        normalizeProduct(product);
        normalizePerUserLimit(product);
        if ("".equals(product.getDetailMedia())) product.setDetailMedia(null);
        if ("".equals(product.getCardMedia())) product.setCardMedia(null);
        return super.save(product);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean updateById(Product product) {
        boolean mediaChange = product.getCoverImage() != null || product.getImages() != null || product.getDetail() != null
                || product.getDescription() != null || product.getDetailMedia() != null || product.getCardMedia() != null
                || product.isPreOrderNoticeSpecified();
        var before = mediaChange ? images(getById(product.getId())) : List.<String>of();
        boolean updated = updateProduct(product);
        if (updated && !before.isEmpty()) PublicImageEvents.detached(mediaEvents, before, images(getById(product.getId())));
        return updated;
    }

    private boolean updateProduct(Product product) {
        if (hasRuleChanges(product)) {
            Product existing = getOne(new LambdaQueryWrapper<Product>()
                    .eq(Product::getId, product.getId()).last("FOR UPDATE"));
            if (existing == null) return false;
            validateRules(product, existing);
        }
        boolean resetNotice = product.isPreOrderNoticeSpecified();
        normalizeProduct(product);
        if (product.getPerUserLimitType() != null || product.getPerUserLimitEnabled() != null
                || product.getPerUserLimitCount() != null) normalizePerUserLimit(product);
        resetNotice &= product.getPreOrderNotice() == null;
        // Omission leaves the current override intact; an explicit empty string restores inheritance.
        boolean resetDetail = "".equals(product.getDetailMedia());
        boolean resetCard = "".equals(product.getCardMedia());
        boolean resetWheel = Boolean.FALSE.equals(product.getLuckyWheelEnabled()) && product.getLuckyWheelId() == null;
        if (resetDetail || resetCard || resetNotice || resetWheel) {
            if (resetDetail) product.setDetailMedia(null);
            if (resetCard) product.setCardMedia(null);
            return update(product, new LambdaUpdateWrapper<Product>().eq(Product::getId, product.getId())
                    .set(resetDetail, Product::getDetailMedia, null)
                    .set(resetCard, Product::getCardMedia, null)
                    .set(resetNotice, Product::getPreOrderNotice, null)
                    .set(resetWheel, Product::getLuckyWheelId, null));
        }
        return super.updateById(product);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean saveOrUpdate(Product product) {
        return product.getId() != null && getById(product.getId()) != null ? updateById(product) : save(product);
    }

    @Override
    public void incrementSalesCount(Long id) {
        if (id != null) jdbc.update("UPDATE product SET sales_count=COALESCE(sales_count,0)+1 WHERE id=? AND deleted=0", id);
    }

    @Override
    public void updateStatus(Long id, Integer status) {
        Product product = new Product();
        product.setId(id);
        product.setStatus(status);
        super.updateById(product);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int updateStatusBatch(List<Long> ids, Integer status) {
        if (status == null || (status != 0 && status != 1)) throw new BusinessException(400, "商品状态无效");
        List<Product> products = requireProducts(ids);
        for (Product product : products) {
            updateStatus(product.getId(), status);
        }
        return products.size();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int updateCategoryBatch(List<Long> ids, Long categoryId) {
        if (categoryId == null) throw new BusinessException(400, "请选择商品分类");
        List<Product> products = requireProducts(ids);
        for (Product product : products) {
            Product patch = new Product();
            patch.setId(product.getId());
            patch.setCategoryId(categoryId);
            super.updateById(patch);
        }
        return products.size();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int adjustPriceBatch(List<Long> ids, String mode, BigDecimal value) {
        if (value == null) throw new BusinessException(400, "请输入调整数值");
        String normalized = mode == null ? "" : mode.trim().toUpperCase();
        if (!Set.of("SET", "PERCENT").contains(normalized)) throw new BusinessException(400, "价格调整方式无效");
        if ("SET".equals(normalized) && value.signum() < 0) throw new BusinessException(400, "商品价格不能为负数");
        if ("PERCENT".equals(normalized) && value.compareTo(BigDecimal.valueOf(-100)) < 0) {
            throw new BusinessException(400, "价格下调比例不能低于 100%");
        }
        List<Product> products = requireProducts(ids);
        for (Product product : products) {
            Product locked = getOne(new LambdaQueryWrapper<Product>()
                    .eq(Product::getId, product.getId()).last("FOR UPDATE"));
            if (locked == null) throw new BusinessException(409, "部分商品不存在或已删除，请刷新列表后重试");
            BigDecimal current = locked.getPrice() == null ? BigDecimal.ZERO : locked.getPrice();
            BigDecimal next = "SET".equals(normalized)
                    ? value
                    : current.multiply(BigDecimal.ONE.add(value.movePointLeft(2)));
            if (next.signum() < 0 || next.compareTo(BigDecimal.valueOf(100_000_000L)) > 0) {
                throw new BusinessException(400, "商品价格超出允许范围");
            }
            Product patch = new Product();
            patch.setId(product.getId());
            patch.setPrice(next.setScale(2, RoundingMode.HALF_UP));
            updateById(patch);
        }
        return products.size();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int copyAsDrafts(List<Long> ids) {
        List<Product> products = requireProducts(ids);
        for (Product source : products) {
            Product copy = new Product();
            copy.setCategoryId(source.getCategoryId());
            String suffix = "（副本）";
            String name = source.getName() == null ? "" : source.getName();
            copy.setName((name.length() + suffix.length() > 128 ? name.substring(0, 128 - suffix.length()) : name) + suffix);
            copy.setSubtitle(source.getSubtitle());
            copy.setDescription(source.getDescription());
            copy.setServiceContent(source.getServiceContent());
            copy.setDetail(source.getDetail());
            copy.setServiceDuration(source.getServiceDuration());
            copy.setServiceMethod(source.getServiceMethod());
            copy.setServiceNotice(source.getServiceNotice());

            copy.setCoverImage(source.getCoverImage());
            copy.setImages(source.getImages());
            copy.setDetailMedia(source.getDetailMedia());
            copy.setCardMedia(source.getCardMedia());
            copy.setPrice(source.getPrice());
            copy.setPreOrderNotice(source.getPreOrderNotice());
            copy.setMinOrderQuantity(source.getMinOrderQuantity());
            copy.setMaxOrderQuantity(source.getMaxOrderQuantity());
            copy.setShowSales(source.getShowSales());
            copy.setPriceHikeEnabled(source.getPriceHikeEnabled());
            copy.setPriceHikeStepSales(source.getPriceHikeStepSales());
            copy.setPriceHikeAmount(source.getPriceHikeAmount());
            copy.setPriceHikeCap(source.getPriceHikeCap());
            // A new draft does not inherit display boosts, sales or a live prize-pool association.
            copy.setStatus(0);
            copy.setSortOrder(source.getSortOrder());
            copy.setIsRecommend(0);
            copy.setRecommendCategoryId(null);
            copy.setAvgRating(BigDecimal.ZERO);
            copy.setReviewCount(0);
            copy.setCommissionRate(source.getCommissionRate());
            copy.setPerUserLimitType(source.getPerUserLimitType());
            copy.setPerUserLimitEnabled(source.getPerUserLimitEnabled());
            copy.setPerUserLimitCount(source.getPerUserLimitCount());
            save(copy);
        }
        return products.size();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int deleteBatch(List<Long> ids) {
        List<Product> products = requireProducts(ids);
        if (!products.isEmpty() && removeByIds(products.stream().map(Product::getId).toList()))
            PublicImageEvents.detached(mediaEvents, products.stream().flatMap(p -> images(p).stream()).toList(), List.of());
        return products.size();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean removeById(java.io.Serializable id) {
        var before = images(getById(id));
        boolean removed = super.removeById(id);
        if (removed) PublicImageEvents.detached(mediaEvents, before, List.of());
        return removed;
    }

    private static List<String> images(Product product) {
        return product == null ? List.of() : PublicImageEvents.fields(product.getCoverImage(), product.getImages(),
                product.getDetail(), product.getDescription(), product.getDetailMedia(), product.getCardMedia(),
                product.getPreOrderNotice());
    }

    private List<Product> requireProducts(List<Long> ids) {
        List<Product> products = listByIds(ids);
        if (products.size() != ids.size()) {
            throw new BusinessException(409, "部分商品不存在或已删除，请刷新列表后重试");
        }
        return products;
    }

    private static String shortText(String value, int max, String label) {
        if (value == null) return null; // omitted on partial updates
        String clean = value.strip();
        if (clean.codePointCount(0, clean.length()) > max) throw new BusinessException(400, label + "超出长度限制");
        return clean; // empty string explicitly clears a field
    }

    private void normalizeProduct(Product product) {
        if (product == null) {
            return;
        }
        product.setServiceDuration(shortText(product.getServiceDuration(), 80, "预计时长"));
        product.setServiceMethod(shortText(product.getServiceMethod(), 160, "服务方式"));
        product.setServiceNotice(shortText(product.getServiceNotice(), 300, "注意事项"));
        product.setImages(ImageListUtils.normalizeSafe(product.getImages(), 12));
        if (product.isPreOrderNoticeSpecified()) {
            product.setPreOrderNotice(ProductNotice.sanitize(product.getPreOrderNotice()));
        }
        if (product.getDetailMedia() != null && !product.getDetailMedia().isEmpty()) {
            product.setDetailMedia(ProductDetailMedia.validate(product.getDetailMedia()));
        }
        if (product.getCardMedia() != null && !product.getCardMedia().isEmpty()) {
            product.setCardMedia(ProductDetailMedia.validate(product.getCardMedia()));
        }
    }

    private boolean hasRuleChanges(Product product) {
        return product.getPrice() != null || product.getMinOrderQuantity() != null || product.getMaxOrderQuantity() != null
                || product.getVirtualSales() != null || product.getPriceHikeEnabled() != null
                || product.getPriceHikeStepSales() != null || product.getPriceHikeAmount() != null
                || product.getPriceHikeCap() != null || product.getLuckyWheelId() != null || product.getLuckyWheelEnabled() != null;
    }

    private void validateRules(Product patch, Product existing) {
        Product merged = new Product();
        if (existing == null) existing = new Product();
        merged.setPrice(or(patch.getPrice(), existing.getPrice()));
        merged.setMinOrderQuantity(or(patch.getMinOrderQuantity(), existing.getMinOrderQuantity()));
        merged.setMaxOrderQuantity(or(patch.getMaxOrderQuantity(), existing.getMaxOrderQuantity()));
        merged.setVirtualSales(or(patch.getVirtualSales(), existing.getVirtualSales()));
        merged.setPriceHikeEnabled(or(patch.getPriceHikeEnabled(), existing.getPriceHikeEnabled()));
        merged.setPriceHikeStepSales(or(patch.getPriceHikeStepSales(), existing.getPriceHikeStepSales()));
        merged.setPriceHikeAmount(or(patch.getPriceHikeAmount(), existing.getPriceHikeAmount()));
        merged.setPriceHikeCap(or(patch.getPriceHikeCap(), existing.getPriceHikeCap()));
        ProductRules.validate(merged);
        if (Boolean.TRUE.equals(merged.getPriceHikeEnabled()) && patch.getId() != null) {
            BigDecimal maxSkuPrice = jdbc.queryForObject("SELECT MAX(price) FROM product_sku WHERE product_id=?",
                    BigDecimal.class, patch.getId());
            if (maxSkuPrice != null) ProductRules.requireCap(maxSkuPrice, merged.getPriceHikeCap());
        }
        boolean enabled = Boolean.TRUE.equals(or(patch.getLuckyWheelEnabled(), existing.getLuckyWheelEnabled()));
        Long wheelId = Boolean.FALSE.equals(patch.getLuckyWheelEnabled()) ? patch.getLuckyWheelId()
                : or(patch.getLuckyWheelId(), existing.getLuckyWheelId());
        if (patch.getLuckyWheelId() != null || Boolean.TRUE.equals(patch.getLuckyWheelEnabled())) {
            if (enabled && wheelId == null) throw new BusinessException(400, "请选择有效的幸运转盘活动");
            if (wheelId != null && (wheelId <= 0 || jdbc.queryForList(
                    "SELECT id FROM lucky_wheel_activity WHERE id=?" + (enabled ? " AND enabled=TRUE" : ""),
                    Long.class, wheelId).isEmpty()))
                throw new BusinessException(400, "幸运转盘活动不存在或未启用");
        }
    }

    private static <T> T or(T patch, T existing) { return patch == null ? existing : patch; }

    private void normalizePerUserLimit(Product product) {
        ProductLimitTypeEnum limitType = ProductLimitTypeEnum.resolve(
                product.getPerUserLimitType(),
                product.getPerUserLimitEnabled(),
                product.getPerUserLimitCount());
        product.setPerUserLimitType(limitType.getCode());
        if (!limitType.isLimited()) {
            product.setPerUserLimitEnabled(0);
            product.setPerUserLimitCount(null);
            return;
        }
        product.setPerUserLimitEnabled(1);
        product.setPerUserLimitCount(1);
    }

}
