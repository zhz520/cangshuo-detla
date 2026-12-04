package com.delta.product.service;

import com.delta.common.exception.BusinessException;
import com.delta.product.entity.Product;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

/** 维护商品规格与库存；匿名目录只返回已启用的规格，建单按服务端价格和库存校验。 */
@Service
@RequiredArgsConstructor
public class ProductSkuService {
    private static final String ROWS = "SELECT id,name,price,available_stock,enabled,revision FROM product_sku WHERE product_id=?";
    private final JdbcTemplate jdbc;

    public record Sku(long id,String name,BigDecimal price,long stock,boolean enabled,long revision) {}
    public record PublishedSku(long id,String name,BigDecimal price,long stock,BigDecimal currentPrice) {}
    public record Catalog(boolean required,List<PublishedSku> items) {}
    public record SaveSku(@Positive Long id,@Positive Long revision,@NotBlank @Size(max=80) String name,
                          @NotNull @DecimalMin("0.01") @DecimalMax("1000000.00") @Digits(integer=7,fraction=2) BigDecimal price,
                          @NotNull @Min(0) @Max(100000000) Long stock,@NotNull Boolean enabled) {}

    public void applyPublishedPrices(List<Product> products){
        if(products.isEmpty())return;
        var byId=new java.util.HashMap<Long,Product>();
        products.forEach(product->byId.put(product.getId(),product));
        var effectiveSales = ProductEffectiveSales.forProducts(jdbc, products.stream()
                .filter(p -> Boolean.TRUE.equals(p.getPriceHikeEnabled())).map(Product::getId).toList());
        for (Product product : products) {
            long sales = effectiveSales.getOrDefault(product.getId(), 0L);
            if (Boolean.TRUE.equals(product.getPriceHikeEnabled())) product.setEffectiveSales(sales);
            product.setDisplaySales(ProductRules.displaySales(product));
            product.setShowSales(!Boolean.FALSE.equals(product.getShowSales()));
            product.setCurrentPrice(ProductRules.currentUnitPrice(product, product.getPrice(), sales));
        }
        new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc).query("""
                SELECT s.product_id,MIN(CASE WHEN s.enabled=TRUE AND s.available_stock>=COALESCE(p.min_order_quantity,1) THEN s.price END) AS starting_price
                FROM product_sku s JOIN product p ON p.id=s.product_id WHERE s.product_id IN (:ids) GROUP BY s.product_id
                """,java.util.Map.of("ids",byId.keySet()),(org.springframework.jdbc.core.RowCallbackHandler) row->{
            var product=byId.get(row.getLong("product_id"));
            product.setSkuRequired(true);
            BigDecimal starting = ProductRules.currentUnitPrice(product, row.getBigDecimal("starting_price"),
                    effectiveSales.getOrDefault(product.getId(), 0L));
            product.setSkuStartingPrice(starting);
            product.setCurrentPrice(starting);
        });
    }

    public void applyAdminEffectiveSales(Product product) {
        if (product.getEffectiveSales() == null)
            product.setEffectiveSales(ProductEffectiveSales.forProduct(jdbc, product.getId()));
    }

    public static void prepareResponse(Product product, boolean detail, boolean staff) {
        String notice = detail ? ProductNotice.sanitize(product.getPreOrderNotice()) : null;
        product.setPreOrderNotice(notice);
        product.setNoticeRevision(ProductNotice.revision(product.getId(), notice));
        if (!staff) {
            product.setVirtualSales(null);
            product.setEffectiveSales(null);
            product.setPriceHikeStepSales(null);
            product.setPriceHikeAmount(null);
            product.setPriceHikeCap(null);
        }
    }

    public List<Sku> manage(long productId) {
        requireProduct(productId,false);
        return rows(productId,false);
    }

    public Catalog catalog(long productId) {
        Product product = priceRules(productId);
        if (product.getStatus()!=1) throw new BusinessException(404,"商品不存在或已下架");
        var all=rows(productId,false);
        long sales = Boolean.TRUE.equals(product.getPriceHikeEnabled()) ? ProductEffectiveSales.forProduct(jdbc, productId) : 0L;
        return new Catalog(!all.isEmpty(),all.stream().filter(Sku::enabled)
                .map(s -> new PublishedSku(s.id,s.name,s.price,s.stock,ProductRules.currentUnitPrice(product,s.price,sales))).toList());
    }

    /** 在调用方建单事务中锁定商品，使规格配置和库存预占有一致的并发边界。 */
    @Transactional(propagation=Propagation.MANDATORY)
    public void lockForOrder(long productId) {
        if (requireProduct(productId,true)!=1) throw new BusinessException(409,"商品已下架");
    }

    public Sku purchasable(long productId,Long skuId,boolean lock) {
        var rows=rows(productId,lock);
        if (rows.isEmpty() && skuId==null) return null;
        if (skuId==null) throw new BusinessException(400,"请选择商品规格");
        return rows.stream().filter(s->s.id==skuId && s.enabled && s.stock>0).findFirst()
                .orElseThrow(()->new BusinessException(409,"规格不存在、已售罄或停售，请重新选择"));
    }

    @Transactional(rollbackFor=Exception.class)
    public void save(long productId,SaveSku input) {
        requireProduct(productId,true);
        Product product = priceRules(productId);
        if (Boolean.TRUE.equals(product.getPriceHikeEnabled()))
            ProductRules.requireCap(input.price, product.getPriceHikeCap());
        String name=input.name.strip();
        try {
            if(input.id==null) {
                if(input.revision!=null) throw new BusinessException(400,"新规格不能指定版本");
                if(rows(productId,true).size()>=50) throw new BusinessException(400,"每件商品最多 50 条规格");
                // The product lock is shared with flash-sale configuration and the order transaction.
                if (!jdbc.queryForList("SELECT id FROM flash_sale_activity WHERE product_id=? AND status=1 AND ends_at>CURRENT_TIMESTAMP FOR UPDATE",Long.class,productId).isEmpty())
                    throw new BusinessException(409,"请先停用该商品的秒杀活动，再配置规格");
                jdbc.update("INSERT INTO product_sku(product_id,name,price,available_stock,enabled) VALUES(?,?,?,?,?)",
                        productId,name,input.price,input.stock,input.enabled);
                return;
            }
            if(input.revision==null) throw new BusinessException(400,"规格版本缺失，请刷新");
            int count=jdbc.update("""
                    UPDATE product_sku SET name=?,price=?,available_stock=?,enabled=?,revision=revision+1
                    WHERE product_id=? AND id=? AND revision=?
                    """,name,input.price,input.stock,input.enabled,productId,input.id,input.revision);
            if(count!=1) throw new BusinessException(409,"规格或库存已变化，请重新加载后编辑");
        } catch (DuplicateKeyException ignored) {
            throw new BusinessException(409,"同一商品下规格名称不能重复");
        }
    }

    private Product priceRules(long productId) {
        return jdbc.query("""
        SELECT status,price_hike_enabled,price_hike_step_sales,price_hike_amount,price_hike_cap
        FROM product WHERE id=? AND deleted=0
        """, (r,n) -> {
            Product p = new Product();
            p.setStatus(r.getInt("status"));
            p.setPriceHikeEnabled(r.getBoolean("price_hike_enabled"));
            p.setPriceHikeStepSales(r.getObject("price_hike_step_sales", Integer.class));
            p.setPriceHikeAmount(r.getBigDecimal("price_hike_amount"));
            p.setPriceHikeCap(r.getBigDecimal("price_hike_cap"));
            return p;
        }, productId).stream().findFirst().orElseThrow(() -> new BusinessException(404, "商品不存在"));
    }

    private int requireProduct(long productId,boolean lock) {
        return jdbc.queryForList("SELECT status FROM product WHERE id=? AND deleted=0"+(lock?" FOR UPDATE":""),
                Integer.class,productId).stream().findFirst().orElseThrow(()->new BusinessException(404,"商品不存在"));
    }
    private List<Sku> rows(long productId,boolean lock) {
        return jdbc.query(ROWS+" ORDER BY id"+(lock?" FOR UPDATE":""),
                (r,n)->new Sku(r.getLong("id"),r.getString("name"),r.getBigDecimal("price"),
                        r.getLong("available_stock"),r.getBoolean("enabled"),r.getLong("revision")),productId);
    }
}
