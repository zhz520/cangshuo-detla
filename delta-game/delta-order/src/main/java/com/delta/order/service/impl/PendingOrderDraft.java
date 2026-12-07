package com.delta.order.service.impl;

import com.delta.common.enums.OrderStatusEnum;
import com.delta.common.utils.IdGenerator;
import com.delta.order.dto.CreateOrderRequest;
import com.delta.order.dto.OrderQuote;
import com.delta.order.entity.Order;
import com.delta.product.entity.Product;
import com.delta.system.service.SysConfigService;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Captures the accepted server quote and deadline before the order row is inserted. */
record PendingOrderDraft(Order order, int payDeadlineMinutes) {
    static PendingOrderDraft from(Long userId, CreateOrderRequest req, Product product, OrderQuote quote,
                                  BigDecimal serverPrice, String noticeRevision, Long assignedCsId, LocalDateTime now,
                                  SysConfigService sysConfigService) {
        Order order = new Order();
        order.setOrderNo(IdGenerator.nextOrderNo());
        order.setUserId(userId);
        order.setProductId(req.getProductId());
        order.setQuantity(quote.getQuantity());
        order.setNoticeRevision(noticeRevision);
        // 商品快照
        order.setProductName(product.getName());
        String specInfo = req.getSpecInfo();
        String label=quote.getSkuId()!=null?quote.getSkuName():specInfo;
        if(label!=null&&!label.isBlank())order.setSpecInfo(com.alibaba.fastjson2.JSON.toJSONString(label));
        order.setAmount(serverPrice);
        order.setBaseAmount(quote.getBaseAmount());
        if (quote.getAddons() != null && !quote.getAddons().isEmpty()) {
            order.setAddonInfo(com.alibaba.fastjson2.JSON.toJSONString(quote.getAddons()));
        }
        order.setAddonAmount(quote.getAddonAmount() != null ? quote.getAddonAmount() : BigDecimal.ZERO);
        if (req.getPreferredTime() != null && !req.getPreferredTime().isBlank()) {
            order.setPreferredTime(req.getPreferredTime().trim());
        }
        order.setPriceIncreaseRate(quote.getPriceIncreaseRate());
        order.setPriceIncreaseAmount(quote.getPriceIncreaseAmount());
        order.setMemberTier(quote.getMemberTier());
        order.setMemberDiscountRate(quote.getMemberDiscountRate());
        order.setMemberDiscountAmount(quote.getMemberDiscountAmount());
        order.setCouponId(quote.getCouponId());
        order.setCouponName(quote.getCouponName());
        order.setCouponDiscountAmount(quote.getCouponDiscountAmount());
        order.setRequestedPlayerLevelId(quote.getPlayerLevelId() == null ? quote.getPaidPlayerLevelId() : quote.getPlayerLevelId());
        order.setPlayerLevelName(quote.getPlayerLevelName());
        // 抽佣比例：商品级优先，否则用系统默认
        if (product.getCommissionRate() != null) {
            order.setCommissionRate(product.getCommissionRate());
        } else {
            String commissionRateStr = sysConfigService.getConfigValue("settlement.commission_rate", "0.1");
            try {
                order.setCommissionRate(new BigDecimal(commissionRateStr));
            } catch (Exception e) {
                order.setCommissionRate(new BigDecimal("0.1"));
            }
        }
        order.setGameAccount(req.getGameAccount() != null ? req.getGameAccount() : "");
        order.setContact(req.getContact() != null ? req.getContact() : "");
        order.setRemark(req.getRemark() != null ? req.getRemark() : "");
        // 动态表单字段
        if (req.getExtraFields() != null && !req.getExtraFields().isEmpty()) {
            order.setExtraFields(com.alibaba.fastjson2.JSON.toJSONString(req.getExtraFields()));
        }
        order.setDesignatedPlayerId(req.getDesignatedPlayerId());
        order.setCsId(assignedCsId);
        order.setStatus(OrderStatusEnum.PENDING_PAYMENT.name());
        int payDeadlineMinutes = Integer.parseInt(sysConfigService.getConfigValue("order.pay_deadline_minutes", "30"));
        order.setPayDeadline(now.plusMinutes(payDeadlineMinutes));
        order.setSettled(0);
        order.setCreatedAt(now);
        order.setUpdatedAt(now);
        return new PendingOrderDraft(order, payDeadlineMinutes);
    }
}
