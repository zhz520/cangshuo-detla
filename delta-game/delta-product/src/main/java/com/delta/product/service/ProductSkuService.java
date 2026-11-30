package com.delta.product.service;

import com.delta.common.exception.BusinessException;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ProductSkuService {
    private static final String ROWS = "SELECT id,name,price,available_stock,enabled,revision FROM product_sku WHERE product_id=?";
    private final JdbcTemplate jdbc;

    public record Sku(long id,String name,BigDecimal price,long stock,boolean enabled,long revision) {}
    public record PublishedSku(long id,String name,BigDecimal price,long stock) {}
    public record Catalog(boolean required,List<PublishedSku> items) {}
    public record SaveSku(@Positive Long id,@Positive Long revision,@NotBlank @Size(max=80) String name,
                          @NotNull @DecimalMin("0.01") @DecimalMax("1000000.00") @Digits(integer=7,fraction=2) BigDecimal price,
                          @NotNull @Min(0) @Max(100000000) Long stock,@NotNull Boolean enabled) {}

    public void applyPublishedPrices(List<com.delta.product.entity.Product> products){
        if(products.isEmpty())return;
        var byId=new java.util.HashMap<Long,com.delta.product.entity.Product>();
        products.forEach(product->byId.put(product.getId(),product));
        new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc).query("""
                SELECT product_id,MIN(CASE WHEN enabled=TRUE AND available_stock>0 THEN price END) AS starting_price
                FROM product_sku WHERE product_id IN (:ids) GROUP BY product_id
                """,java.util.Map.of("ids",byId.keySet()),(org.springframework.jdbc.core.RowCallbackHandler) row->{
            var product=byId.get(row.getLong("product_id"));
            product.setSkuRequired(true);
            product.setSkuStartingPrice(row.getBigDecimal("starting_price"));
        });
    }

    public List<Sku> manage(long productId) {
        requireProduct(productId,false);
        return rows(productId,false);
    }

    public Catalog catalog(long productId) {
        if (requireProduct(productId,false)!=1) throw new BusinessException(404,"商品不存在或已下架");
        var all=rows(productId,false);
        return new Catalog(!all.isEmpty(),all.stream().filter(Sku::enabled)
                .map(s->new PublishedSku(s.id,s.name,s.price,s.stock)).toList());
    }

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
        String name=input.name.strip();
        try {
            if(input.id==null) {
                if(input.revision!=null) throw new BusinessException(400,"新规格不能指定版本");
                if(rows(productId,true).size()>=50) throw new BusinessException(400,"每件商品最多 50 条规格");
                // The product lock is shared with flash-sale configuration and the order transaction.
                if (!jdbc.queryForList("SELECT id FROM flash_sale_activity WHERE product_id=? AND status=1 AND ends_at>=CURRENT_TIMESTAMP FOR UPDATE",Long.class,productId).isEmpty())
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
