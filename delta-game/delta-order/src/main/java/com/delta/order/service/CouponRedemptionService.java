package com.delta.order.service;

import com.delta.common.exception.BusinessException;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** 管理订单优惠券的预占、释放和核销；以券的持有人、状态与有效期限制变更。 */
@Service
@RequiredArgsConstructor
public class CouponRedemptionService {
    private final JdbcTemplate jdbc;
    private final SysConfigService configs;

    public record CouponDiscount(Long couponId, String name, BigDecimal discount) {}

    public CouponDiscount quote(Long userId, Long couponId, BigDecimal orderAmount) {
        if (couponId == null) return new CouponDiscount(null, null, BigDecimal.ZERO);
        ensureRedeemEnabled();
        var rows = jdbc.queryForList("SELECT uc.id,uc.status,uc.expires_at,ct.name,ct.type,ct.coupon_value,ct.min_spend " +
                "FROM user_coupon uc JOIN coupon_template ct ON ct.id=uc.template_id " +
                "WHERE uc.id=? AND uc.user_id=? AND uc.status='AVAILABLE'", couponId, userId);
        if (rows.isEmpty()) throw new BusinessException(409, "优惠券不可用或已使用");
        var row = rows.get(0);
        if (row.get("expires_at") != null && ((java.sql.Timestamp) row.get("expires_at")).toInstant().isBefore(java.time.Instant.now()))
            throw new BusinessException(409, "优惠券已过期");
        BigDecimal min = (BigDecimal) row.get("min_spend");
        if (min != null && orderAmount.compareTo(min) < 0) throw new BusinessException(409, "订单金额未达到优惠券门槛");
        BigDecimal value = (BigDecimal) row.get("coupon_value");
        BigDecimal discount = "DISCOUNT".equals(row.get("type"))
                ? orderAmount.multiply(BigDecimal.ONE.subtract(value))
                : value;
        discount = discount.setScale(2, RoundingMode.HALF_UP).max(BigDecimal.ZERO)
                .min(orderAmount.subtract(new BigDecimal("0.01")).max(BigDecimal.ZERO));
        return new CouponDiscount(couponId, String.valueOf(row.get("name")), discount);
    }

    /** 预占只匹配当前买家尚可用且未过期的券；抢占失败由调用方回滚下单事务。 */
    @Transactional(rollbackFor = Exception.class)
    public void lock(Long userId, Long couponId, Long orderId) {
        ensureRedeemEnabled();
        int updated = jdbc.update("UPDATE user_coupon SET status='LOCKED',used_order_id=? " +
                        "WHERE id=? AND user_id=? AND status='AVAILABLE' AND expires_at>CURRENT_TIMESTAMP",
                orderId, couponId, userId);
        if (updated != 1) throw new BusinessException(409, "优惠券正在被其他订单使用");
    }

    /** 只释放绑定该订单的预占券；已过期的券不会恢复为可用。 */
    @Transactional(rollbackFor = Exception.class)
    public void release(Long orderId) {
        jdbc.update("UPDATE user_coupon SET status=CASE WHEN expires_at<=CURRENT_TIMESTAMP THEN 'EXPIRED' ELSE 'AVAILABLE' END," +
                "used_order_id=NULL WHERE used_order_id=? AND status='LOCKED'", orderId);
    }

    /** 支付侧仅把该订单仍预占的券转成已使用，重复调用不会重写已用记录。 */
    @Transactional(rollbackFor = Exception.class)
    public void consume(Long orderId) {
        jdbc.update("UPDATE user_coupon SET status='USED',used_at=CURRENT_TIMESTAMP WHERE used_order_id=? AND status='LOCKED'", orderId);
    }

    private void ensureRedeemEnabled() {
        if (!"true".equalsIgnoreCase(configs.getConfigValue("marketing.coupon.redeem_enabled", "true")))
            throw new BusinessException(403, "优惠券使用已暂停，请选择其他支付方式或稍后再试");
    }
}
