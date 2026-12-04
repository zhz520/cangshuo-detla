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
        hold(orderId, skuId, productId, 1);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(long orderId, long skuId, long productId, int quantity) {
        if (quantity < 1) throw new BusinessException(400, "购买数量必须大于 0");
        int changed = jdbc.update("""
                UPDATE product_sku SET available_stock=available_stock-?, revision=revision+1
                WHERE id=? AND product_id=? AND enabled=TRUE AND available_stock>=?
                """, quantity, skuId, productId, quantity);
        if (changed != 1) throw new BusinessException(409, "规格已售罄或停售，请重新选择");
        jdbc.update("INSERT INTO order_sku_hold(order_id,sku_id,quantity) VALUES(?,?,?)", orderId, skuId, quantity);
    }

    private record Hold(long skuId, int quantity) {}

    /** 只归还已取消订单中尚未释放的预占；占用记录标记与库存回增必须在同一事务完成。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseCancelled(long orderId) {
        List<Hold> holds = jdbc.query("""
                SELECT h.sku_id,h.quantity FROM order_sku_hold h JOIN `order` o ON o.id=h.order_id
                WHERE h.order_id=? AND h.released_at IS NULL AND o.status='CANCELLED' FOR UPDATE
                """, (r,n) -> new Hold(r.getLong(1),r.getInt(2)), orderId);
        if (holds.isEmpty()) return;
        Hold hold = holds.get(0);
        if (jdbc.update("UPDATE order_sku_hold SET released_at=CURRENT_TIMESTAMP WHERE order_id=? AND released_at IS NULL",orderId) != 1)
            return;
        if (jdbc.update("UPDATE product_sku SET available_stock=available_stock+?,revision=revision+1 WHERE id=?",hold.quantity(),hold.skuId()) != 1)
            throw new IllegalStateException("SKU reservation has no inventory row");
    }
}
