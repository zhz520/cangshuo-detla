package com.delta.user.dto;

import com.delta.common.utils.ProductDetailMedia;
import com.delta.product.dto.PublicCategorySummary;
import com.delta.product.entity.Product;
import com.delta.system.entity.Banner;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record PublicBootstrap(Map<String, String> site, List<BannerCard> banners,
                              List<PublicCategorySummary> categories, List<ProductCard> products) {
    public PublicBootstrap {
        site = Collections.unmodifiableMap(new LinkedHashMap<>(site));
        banners = List.copyOf(banners);
        categories = List.copyOf(categories);
        products = List.copyOf(products);
    }

    public record BannerCard(Long id, String imageUrl, String title, String subtitle, String buttonText,
                             String linkType, String linkValue) {
        public static BannerCard from(Banner banner) {
            return new BannerCard(banner.getId(), banner.getImageUrl(), banner.getTitle(), banner.getSubtitle(),
                    banner.getButtonText(), banner.getLinkType(), banner.getLinkValue());
        }
    }

    public record ProductCard(Long id, String name, String subtitle, String coverImage, BigDecimal price,
                              boolean skuRequired, BigDecimal skuStartingPrice, String cardMedia,
                              boolean showSales, long displaySales, BigDecimal currentPrice) {
        public static ProductCard from(Product product) {
            return new ProductCard(product.getId(), product.getName(), product.getSubtitle(), product.getCoverImage(),
                    product.getPrice(), Boolean.TRUE.equals(product.getSkuRequired()), product.getSkuStartingPrice(),
                    ProductDetailMedia.readOverride(product.getCardMedia()), !Boolean.FALSE.equals(product.getShowSales()),
                    product.getDisplaySales() == null ? 0L : product.getDisplaySales(), product.getCurrentPrice());
        }
    }
}
