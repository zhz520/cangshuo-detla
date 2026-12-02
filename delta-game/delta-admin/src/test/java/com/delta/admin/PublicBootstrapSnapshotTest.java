package com.delta.admin;

import com.delta.product.dto.PublicCategorySummary;
import com.delta.product.entity.Product;
import com.delta.system.entity.Banner;
import com.delta.user.dto.PublicBootstrap;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PublicBootstrapSnapshotTest {
    @Test
    void snapshotRetainsNeitherMutableEntitiesNorSourceCollections() {
        var site = new LinkedHashMap<>(Map.of("site_name", "test storefront"));
        var banner = new Banner();
        banner.setTitle("first slide");
        var product = new Product();
        product.setSkuRequired(true);
        product.setSkuStartingPrice(new BigDecimal("12.50"));
        var banners = new ArrayList<>(List.of(PublicBootstrap.BannerCard.from(banner)));
        var roots = new ArrayList<>(List.of(new PublicCategorySummary(1L, "Root", null, 56, true, null, false)));
        var cards = new ArrayList<>(List.of(PublicBootstrap.ProductCard.from(product)));

        var snapshot = new PublicBootstrap(site, banners, roots, cards);
        site.clear();
        banner.setTitle("replacement");
        product.setSkuStartingPrice(BigDecimal.ZERO);
        banners.clear();
        roots.clear();
        cards.clear();

        assertThat(snapshot.site()).containsEntry("site_name", "test storefront");
        assertThat(snapshot.banners().get(0).title()).isEqualTo("first slide");
        assertThat(snapshot.categories().get(0).name()).isEqualTo("Root");
        assertThat(snapshot.products().get(0).skuStartingPrice()).isEqualByComparingTo("12.50");
        assertThatThrownBy(() -> snapshot.site().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snapshot.banners().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snapshot.categories().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snapshot.products().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
