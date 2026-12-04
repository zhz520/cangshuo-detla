package com.delta.product.service;

import com.delta.common.exception.BusinessException;
import com.delta.common.utils.Money;
import com.delta.product.entity.Product;

import java.math.BigDecimal;

public final class ProductRules {
    private ProductRules() {}

    public static int minimum(Product product) {
        return product.getMinOrderQuantity() == null ? 1 : product.getMinOrderQuantity();
    }

    public static int maximum(Product product) {
        return product.getMaxOrderQuantity() == null ? 0 : product.getMaxOrderQuantity();
    }

    public static int requireQuantity(Product product, Integer requested, boolean flashSale) {
        int quantity = requested == null ? 1 : requested;
        if (flashSale && quantity != 1) throw new BusinessException(400, "秒杀商品每单限购 1 件");
        if (quantity < minimum(product))
            throw new BusinessException(400, "该商品每单至少购买 " + minimum(product) + " 件");
        if (maximum(product) != 0 && quantity > maximum(product))
            throw new BusinessException(400, "该商品每单最多购买 " + maximum(product) + " 件");
        return quantity;
    }

    /** 校验起购量、限购量、展示销量和涨价参数；最大数量 0 表示不限购。 */
    public static void validate(Product rule) {
        int min = minimum(rule), max = maximum(rule);
        if (min < 1 || max < 0 || max != 0 && max < min)
            throw new BusinessException(400, "最小下单数量须大于等于 1，最大数量为 0 或不小于最小数量");
        if (rule.getVirtualSales() != null && rule.getVirtualSales() < 0)
            throw new BusinessException(400, "基础展示销量不能为负数");
        if (rule.getPriceHikeStepSales() != null && rule.getPriceHikeStepSales() < 1)
            throw new BusinessException(400, "涨价阶梯销量须大于等于 1");
        if (rule.getPriceHikeAmount() != null) Money.positive(rule.getPriceHikeAmount());
        if (rule.getPriceHikeCap() != null) Money.positive(rule.getPriceHikeCap());
        if (Boolean.TRUE.equals(rule.getPriceHikeEnabled())) {
            if (rule.getPriceHikeStepSales() == null || rule.getPriceHikeAmount() == null || rule.getPriceHikeCap() == null)
                throw new BusinessException(400, "开启动态涨价必须填写阶梯销量、涨价金额和封顶价");
            requireCap(rule.getPrice(), rule.getPriceHikeCap());
        }
    }

    public static void requireCap(BigDecimal base, BigDecimal cap) {
        if (Money.positive(base).compareTo(cap) > 0)
            throw new BusinessException(400, "涨价封顶价不能低于商品基础价或任一规格价格");
    }

    /** 启用涨价才按有效销量和规则计算当前价格，未启用直接保留基础单价。 */
    public static BigDecimal currentUnitPrice(Product product, BigDecimal base, long sales) {
        if (!Boolean.TRUE.equals(product.getPriceHikeEnabled()) || base == null) return base;
        // The product row lock serializes validation with SKU edits and checkout.
        if (product.getPriceHikeStepSales() == null || product.getPriceHikeStepSales() < 1
                || product.getPriceHikeAmount() == null || product.getPriceHikeAmount().signum() <= 0
                || product.getPriceHikeCap() == null || product.getPriceHikeCap().compareTo(base) < 0)
            throw new BusinessException(409, "商品动态涨价配置无效，请联系客服");
        return base.add(product.getPriceHikeAmount().multiply(BigDecimal.valueOf(sales / product.getPriceHikeStepSales())))
                .min(product.getPriceHikeCap());
    }

    public static long displaySales(Product product) {
        return (product.getSalesCount() == null ? 0L : Math.max(0, product.getSalesCount()))
                + (product.getVirtualSales() == null ? 0L : Math.max(0, product.getVirtualSales()));
    }
}
