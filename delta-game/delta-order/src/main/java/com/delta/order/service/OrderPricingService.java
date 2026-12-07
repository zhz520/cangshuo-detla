package com.delta.order.service;

import com.delta.common.domain.PlayerPriceConfig;
import com.delta.common.exception.BusinessException;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.common.membership.MembershipTierRules;
import com.delta.common.membership.CustomerMembershipQuery;
import com.delta.common.utils.Money;
import com.delta.order.dto.OrderQuote;
import com.delta.product.entity.Product;
import com.delta.product.service.ProductService;
import com.delta.product.service.ProductRules;
import com.delta.product.service.ProductEffectiveSales;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/** 从服务端商品、规格、打手和优惠信息生成报价；实际建单可要求锁定规格。 */
@Service
@RequiredArgsConstructor
public class OrderPricingService {
    private final ProductService products;
    private final CrossModuleMapper crossModuleMapper;
    private final SysConfigService configs;
    private final JdbcTemplate jdbc;
    private final CouponRedemptionService couponRedemption;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private FlashSaleService flashSale;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.delta.product.service.ProductAddonService addons;
    private final com.delta.product.service.ProductSkuService skus;

    public OrderQuote quote(Long productId,Long playerId,Integer levelId) {
        return quote(productId,playerId,levelId,null);
    }

    public OrderQuote quote(Long productId,Long playerId,Integer levelId,Long userId) {
        return quote(productId,playerId,levelId,userId,null);
    }

    public OrderQuote quote(Long productId,Long playerId,Integer levelId,Long userId,Long couponId) {
        return quote(productId,playerId,levelId,userId,couponId,null,false);
    }

    public OrderQuote quote(Long productId,Long playerId,Integer levelId,Long userId,Long couponId,Long skuId,boolean lockSku) {
        return quote(productId,playerId,levelId,userId,couponId,skuId,lockSku,null);
    }

    public OrderQuote quote(Long productId,Long playerId,Integer levelId,Long userId,Long couponId,Long skuId,
                           boolean lockSku,Integer requestedQuantity) {
        return quote(productId,playerId,levelId,userId,couponId,skuId,lockSku,requestedQuantity,null);
    }

    public OrderQuote quote(Long productId,Long playerId,Integer levelId,Long userId,Long couponId,Long skuId,
                           boolean lockSku,Integer requestedQuantity,List<Long> addonIds) {
        if(productId==null || productId<=0 || playerId!=null&&playerId<=0 || levelId!=null&&levelId<=0)
            throw new BusinessException(400,"请选择有效的商品和打手");
        if(playerId!=null && levelId!=null) throw new BusinessException(400,"指定打手和指定等级不能同时选择");
        Product product=products.getById(productId);
        if(product==null) throw new BusinessException(404,"商品不存在");
        var offer = flashSale == null ? null : flashSale.offer(productId, userId);
        int quantity = ProductRules.requireQuantity(product, requestedQuantity, offer != null);
        if (offer != null) {
            if (playerId != null || levelId != null || couponId != null || skuId != null || (addonIds != null && !addonIds.isEmpty()))
                throw new BusinessException(400, "秒杀商品不支持指定打手、等级、规格、附加服务或优惠券叠加");
            BigDecimal flashPrice = offer.price();
            OrderQuote quote = new OrderQuote();
            quote.setProductId(productId);
            quote.setProductName(product.getName());
            quote.setQuantity(quantity);
            quote.setUnitPrice(flashPrice);
            quote.setBaseAmount(flashPrice);
            quote.setAddons(List.of());
            quote.setAddonAmount(BigDecimal.ZERO);
            quote.setFlashSale(true);
            quote.setFlashActivityId(offer.activityId());
            quote.setFlashEndsAtMs(offer.endsAtMs());
            quote.setServerNow(offer.serverNow());
            quote.setPriceIncreaseRate(BigDecimal.ZERO);
            quote.setPriceIncreaseAmount(BigDecimal.ZERO);
            quote.setMemberTier(null);
            quote.setMemberDiscountRate(BigDecimal.ONE);
            quote.setMemberDiscountAmount(BigDecimal.ZERO);
            quote.setCouponDiscountAmount(BigDecimal.ZERO);
            quote.setAmount(flashPrice);
            return quote;
        }
        if(!Integer.valueOf(1).equals(product.getStatus())) throw new BusinessException(400,"商品已下架");
        if(skuId!=null && skuId<=0) throw new BusinessException(400,"请选择有效的商品规格");
        var sku=skus.purchasable(productId,skuId,lockSku);
        if (sku != null && sku.stock() < quantity)
            throw new BusinessException(409, "当前规格库存不足，请减少购买数量");
        var selectedAddons = addons == null
                ? (addonIds != null && !addonIds.isEmpty() ? throwMissingAddons() : java.util.List.<com.delta.product.service.ProductAddonService.Addon>of())
                : addons.purchasable(productId, addonIds, lockSku);
        BigDecimal addonAmount = selectedAddons.stream()
                .map(com.delta.product.service.ProductAddonService.Addon::price)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        long effectiveSales = Boolean.TRUE.equals(product.getPriceHikeEnabled()) ? ProductEffectiveSales.forProduct(jdbc, productId) : 0;
        BigDecimal currentUnitPrice = Money.positive(ProductRules.currentUnitPrice(product,
                sku == null ? product.getPrice() : sku.price(), effectiveSales));
        BigDecimal base=Money.positive(currentUnitPrice.multiply(BigDecimal.valueOf(quantity))).setScale(2,RoundingMode.UNNECESSARY);
        PlayerPriceConfig config=null;
        if(playerId!=null) {
            config=availablePlayer(playerId);
        } else if(levelId!=null) {
            config=crossModuleMapper.selectEnabledLevelPrice(levelId);
            if(config==null) throw new BusinessException(400,"打手等级已停用，请重新选择");
        }
        BigDecimal rate = rate(config);
        BigDecimal extra=base.multiply(rate).movePointLeft(2).setScale(2,RoundingMode.HALF_UP);

        BigDecimal preDiscount=Money.positive(base.add(addonAmount).add(extra));
        BigDecimal gross=preDiscount;
        String memberTier=null;
        BigDecimal memberRate=BigDecimal.ONE;
        BigDecimal memberDiscount=BigDecimal.ZERO;
        if(userId!=null&&"true".equalsIgnoreCase(configs.getConfigValue("membership.enabled","false"))){
            List<MembershipTierRules.Tier> tiers=MembershipTierRules.parseStrict(
                    configs.getConfigValue("membership.tiers", MembershipTierRules.DEFAULT_TIERS_JSON));
            var selected = new CustomerMembershipQuery(jdbc).account(userId).effective(tiers);
            memberTier=selected.name();
            memberRate=selected.discountRate();
            memberDiscount=gross.multiply(BigDecimal.ONE.subtract(memberRate)).setScale(2,RoundingMode.HALF_UP);
            gross=Money.positive(gross.subtract(memberDiscount));
            memberDiscount=preDiscount.subtract(gross);
        }
        Long usedCoupon=null;
        String couponName=null;
        BigDecimal couponDiscount=BigDecimal.ZERO;
        if(couponId!=null){
            if(userId==null)throw new BusinessException(401,"登录后才能使用优惠券");
            CouponRedemptionService.CouponDiscount coupon=couponRedemption.quote(userId,couponId,gross);
            usedCoupon=coupon.couponId();couponName=coupon.name();couponDiscount=coupon.discount();
            gross=Money.positive(gross.subtract(couponDiscount));
        }
        OrderQuote quote=new OrderQuote();
        quote.setProductId(productId);quote.setProductName(product.getName());
        quote.setQuantity(quantity);
        quote.setUnitPrice(currentUnitPrice);
        if(sku!=null){ quote.setSkuId(sku.id()); quote.setSkuName(sku.name()); }
        quote.setAddons(selectedAddons.stream().map(a -> new OrderQuote.SelectedAddon(a.id(), a.name(), a.price())).toList());
        quote.setAddonAmount(addonAmount);
        quote.setDesignatedPlayerId(playerId);quote.setPlayerLevelId(levelId);
        if (playerId != null && extra.signum() > 0) quote.setPaidPlayerLevelId(config.getLevelId());
        quote.setPlayerLevelName(config==null?null:config.getLevelName());
        quote.setBaseAmount(base);quote.setPriceIncreaseRate(rate);quote.setPriceIncreaseAmount(extra);
        quote.setMemberTier(memberTier);quote.setMemberDiscountRate(memberRate);quote.setMemberDiscountAmount(memberDiscount);
        quote.setCouponId(usedCoupon);quote.setCouponName(couponName);quote.setCouponDiscountAmount(couponDiscount);
        quote.setAmount(gross);
        return quote;
    }

    private static java.util.List<com.delta.product.service.ProductAddonService.Addon> throwMissingAddons() {
        throw new BusinessException(409, "所选附加服务暂不可用，请刷新重试");
    }

    private PlayerPriceConfig availablePlayer(long id){
        var config=crossModuleMapper.selectOrderablePlayerPrice(id);
        if(config==null) throw new BusinessException(400,"指定打手暂不可接单，请重新选择");
        int max=OrderAssignmentRules.maxConcurrent(configs);
        if(OrderAssignmentRules.activeOrders(crossModuleMapper, id)>=max)
            throw new BusinessException(400,"指定打手当前订单已满，请重新选择");
        return config;
    }

    /** 指定或更换打手时读取目标打手的涨价比例；存在秒杀认领的订单不允许指定。 */
    public BigDecimal reassignmentRate(long orderId,long playerId){
        if(playerId<=0) throw new BusinessException(400,"请选择有效的打手");
        if(flashSale!=null && flashSale.hasClaim(orderId))
            throw new BusinessException(400,"秒杀订单不支持指定打手");
        return rate(availablePlayer(playerId));
    }

    private BigDecimal rate(PlayerPriceConfig config){
        BigDecimal rate=config==null?BigDecimal.ZERO:config.getPriceIncreaseRate();
        if(rate==null || rate.signum()<0 || rate.compareTo(new BigDecimal("100"))>0 || rate.stripTrailingZeros().scale()>2)
            throw new BusinessException(400,"打手涨价设置异常，请联系客服");
        return rate;
    }
}
