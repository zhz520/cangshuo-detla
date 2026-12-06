package com.delta.order.service.impl;

import com.delta.common.exception.BusinessException;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.order.dto.CreateOrderRequest;
import com.delta.order.dto.OrderQuote;
import com.delta.order.service.OrderPricingService;
import com.delta.product.entity.Product;
import com.delta.product.enums.ProductLimitTypeEnum;
import com.delta.system.service.SysConfigService;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Checkout rules shared by online purchases and orders entered on behalf of a buyer. */
record PendingOrderCheckout(Long userId, Long adminId) {
    static PendingOrderCheckout online(Long userId) {
        return new PendingOrderCheckout(userId, null);
    }

    static PendingOrderCheckout manual(Long userId, Long adminId) {
        return new PendingOrderCheckout(userId, Objects.requireNonNull(adminId));
    }

    String source() { return adminId == null ? "ONLINE" : "MANUAL"; }
    String operatorType() { return adminId == null ? "USER" : "ADMIN"; }
    Long operatorId() { return adminId == null ? userId : adminId; }
    String progressContent() { return adminId == null ? "创建订单" : "管理员创建待支付订单"; }

    void validateRequest(CreateOrderRequest req, JdbcTemplate jdbc, SysConfigService sysConfigService) {
        if ("false".equalsIgnoreCase(sysConfigService.getConfigValue("order.purchase_enabled", "true"))) {
            throw new BusinessException(403, "前台购买功能已暂停，请稍后再试");
        }
        // 手工录单与线上下单都锁定买家账号，使同一买家的限购检查和订单写入串行。
        if(userId==null || jdbc.queryForList("SELECT id FROM `user` WHERE id=? AND deleted=0 AND status=1 FOR UPDATE",userId).isEmpty())
            throw new BusinessException(403,"账号不可用，请重新登录");
        if ("REQUIRED".equalsIgnoreCase(sysConfigService.getConfigValue("identity.prompt_mode", "OFF"))) {
            List<Map<String, Object>> verified = jdbc.queryForList(
                    "SELECT status FROM identity_verification WHERE user_id=? LIMIT 1", userId);
            boolean approved = !verified.isEmpty() && "APPROVED".equals(String.valueOf(verified.get(0).get("status")));
            if (!approved) {
                List<Map<String, Object>> guestRows = jdbc.queryForList(
                        "SELECT COALESCE(is_guest, 0) AS is_guest FROM `user` WHERE id=? LIMIT 1", userId);
                boolean isGuest = !guestRows.isEmpty() && ((Number) guestRows.get(0).get("is_guest")).intValue() == 1;
                throw new BusinessException(403, isGuest
                        ? "当前站点要求完成实名认证后方可下单，请先登录并完成实名认证"
                        : "请先完成实名认证后再下单");
            }
        }
        if(req.getExtraFields()!=null&&req.getExtraFields().entrySet().stream().anyMatch(entry->entry.getKey()==null||entry.getKey().isBlank()||entry.getKey().length()>64||entry.getValue()==null||entry.getValue().length()>500))
            throw new BusinessException(400,"下单附加信息格式不正确");
    }

    void checkPurchaseLimit(Product product, LocalDateTime now, CrossModuleMapper crossModuleMapper) {
        ProductLimitTypeEnum limitType = ProductLimitTypeEnum.resolve(
                product.getPerUserLimitType(),
                product.getPerUserLimitEnabled(),
                product.getPerUserLimitCount());
        if (limitType.isLimited()) {
            LocalDateTime windowStart = limitType.resolveWindowStart(now);
            int boughtTimes = windowStart == null
                    ? crossModuleMapper.countUserProductOrders(userId, product.getId())
                    : crossModuleMapper.countUserProductOrdersSince(userId, product.getId(), windowStart);
            if (boughtTimes > 0) {
                throw new BusinessException(limitType.getExceededMessage());
            }
        }
    }

    OrderQuote quoteForCreation(OrderPricingService pricing, CreateOrderRequest req, boolean batch) {
        OrderQuote quote = (req.getAddonIds() == null || req.getAddonIds().isEmpty())
                ? pricing.quote(req.getProductId(),req.getDesignatedPlayerId(),req.getPlayerLevelId(),userId,req.getCouponId(),req.getSkuId(),true,req.getQuantity())
                : pricing.quote(req.getProductId(),req.getDesignatedPlayerId(),req.getPlayerLevelId(),userId,req.getCouponId(),req.getSkuId(),true,req.getQuantity(),req.getAddonIds());
        if (batch && quote.isFlashSale())
            throw new BusinessException(400, "秒杀商品暂不支持合并结算，请单独下单");
        return quote;
    }

    BigDecimal acceptedPrice(CreateOrderRequest req, OrderQuote quote) {
        BigDecimal serverPrice = quote.getAmount();
        // Existing authorized manual orders may omit an amount; never accept a mismatched amount when provided.
        if (req.getAmount() == null ? adminId == null : serverPrice.compareTo(req.getAmount()) != 0) {
            throw new BusinessException(409, "价格已变化，请核对最新金额后重新提交");
        }
        return serverPrice;
    }
}
