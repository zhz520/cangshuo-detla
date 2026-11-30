package com.delta.common.order;

import com.delta.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Inventory and its durable hold belong to the current tenant's transactional datasource. */
@Repository
@RequiredArgsConstructor
public class SkuStock {
    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(long orderId, long skuId, long productId) {
        int changed = jdbc.update("""
                UPDATE product_sku SET available_stock=available_stock-1, revision=revision+1
                WHERE id=? AND product_id=? AND enabled=TRUE AND available_stock>0
                """, skuId, productId);
        if (changed != 1) throw new BusinessException(409, "规格已售罄或停售，请重新选择");
        jdbc.update("INSERT INTO order_sku_hold(order_id,sku_id) VALUES(?,?)", orderId, skuId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseCancelled(long orderId) {
        List<Long> ids = jdbc.queryForList("""
                SELECT h.sku_id FROM order_sku_hold h JOIN `order` o ON o.id=h.order_id
                WHERE h.order_id=? AND h.released_at IS NULL AND o.status='CANCELLED' FOR UPDATE
                """, Long.class, orderId);
        if (ids.isEmpty()) return;
        if (jdbc.update("UPDATE order_sku_hold SET released_at=CURRENT_TIMESTAMP WHERE order_id=? AND released_at IS NULL",orderId) != 1)
            return;
        if (jdbc.update("UPDATE product_sku SET available_stock=available_stock+1,revision=revision+1 WHERE id=?",ids.get(0)) != 1)
            throw new IllegalStateException("SKU reservation has no inventory row");
    }
}
