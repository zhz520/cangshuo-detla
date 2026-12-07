package com.delta.player.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.customer.BuyerPrivacy;
import com.delta.common.domain.PageQuery;
import com.delta.common.exception.BusinessException;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.order.entity.Order;
import com.delta.order.service.OrderAcceptanceRefund;
import com.delta.order.service.OrderAssignmentRules;
import com.delta.order.service.OrderDispatchRelease;
import com.delta.order.service.OrderService;
import com.delta.player.entity.Player;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.common.membership.CustomerMembershipQuery;
import lombok.RequiredArgsConstructor;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** 提供打手大厅和接单挑战；筛选或挑战通过并不等于订单已被认领。 */
@Service
@RequiredArgsConstructor
public class PlayerOrderHallService {
    private final OrderService orderService;
    private final PlayerService playerService;
    private final CustomerMembershipQuery memberships;
    private final CrossModuleMapper crossModuleMapper;
    private final com.delta.common.security.service.VerificationService verification;
    private final com.delta.system.service.RewardGrabRulesService grabRules;

    public java.util.Map<String, Object> challenge(Long orderId, String deviceId, String userAgent, String remoteAddress) {
        Long id=SecurityUtils.getUserId();Player p=playerService.getById(id);
        if(p==null || !"ACTIVE".equals(p.getStatus())) throw new BusinessException(403,"打手账号状态不允许接单");
        if(!Integer.valueOf(1).equals(p.getIsOnline())) throw new BusinessException(400,"当前处于休息中，请先开启接单状态后再接单");
        Order o=orderService.getById(orderId);
        if (o != null && Integer.valueOf(1).equals(o.getArchived())) throw new BusinessException(404,"订单不存在");
        if (o != null && OrderAcceptanceRefund.blocksPlayer(o, id, orderService))
            throw new BusinessException(409, OrderAcceptanceRefund.MESSAGE);
        if(o==null || !("PAID".equals(o.getStatus())&&o.getPlayerId()==null || "ASSIGNED".equals(o.getStatus())&&id.equals(o.getPlayerId()))
                || o.getDesignatedPlayerId()!=null&&!id.equals(o.getDesignatedPlayerId())) throw new BusinessException(409,"订单已被抢或当前不可接单");
        if ("PAID".equals(o.getStatus()) && !OrderDispatchRelease.canGrabAfterRelease(orderService, orderId, id))
            throw new BusinessException(403, "您的原指派已解除，请等待客服重新指派");
        OrderAssignmentRules.requireVerifiablePrimary(o, id);
        if (orderService.exists(new LambdaQueryWrapper<Order>().eq(Order::getId, orderId).exists(OrderDispatchRelease.OPEN_COMPLAINT)))
            throw new BusinessException(409, "订单存在未结投诉，暂不能接单");
        boolean required=!Integer.valueOf(0).equals(crossModuleMapper.selectGrabCaptchaRequired(id));
        if(o.getRequestedPlayerLevelId()!=null&&!o.getRequestedPlayerLevelId().equals(p.getLevel()))
            throw new BusinessException(403,"该订单仅限所选等级的打手接单");
        var rule=grabRules.get();var result=new java.util.HashMap<String,Object>();result.put("required",required);
        result.put("refreshSeconds",rule.captchaRefreshSeconds());result.put("expiresIn",rule.captchaSeconds());
        if(required) result.putAll(verification.grabCaptcha(id,orderId,deviceId,userAgent,remoteAddress,rule.captchaSeconds(),rule.captchaAttempts(),rule.captchaRefreshSeconds()));
        return result;
    }

    public Page<Order> hall(PageQuery query, String categoryIds) {
        Long playerId = SecurityUtils.getUserId();
        LambdaQueryWrapper<Order> w = new LambdaQueryWrapper<Order>()
                .eq(Order::getStatus, "PAID")
                .eq(Order::getArchived, 0)
                .isNull(Order::getPlayerId)
                .notExists(OrderAcceptanceRefund.BLOCKING_REQUEST)
                .notExists(OrderAcceptanceRefund.BLOCKING_CHANNEL)
                .notExists(OrderDispatchRelease.OPEN_COMPLAINT)
                .apply(OrderDispatchRelease.FORMER_PRIMARY, playerId)
                .apply("(NOT " + com.delta.common.order.OrderLifecycleGuard.PREMIUM_WITHOUT_LEVEL
                        + " OR designated_player_id = {0})", playerId)
                // 显示未指定打手的订单 + 指定给当前打手的订单
                .and(aw -> aw.isNull(Order::getDesignatedPlayerId)
                        .or().eq(Order::getDesignatedPlayerId, playerId))
                .and(aw -> aw.isNull(Order::getRequestedPlayerLevelId)
                        .or().eq(Order::getRequestedPlayerLevelId, crossModuleMapper.selectPlayerLevel(playerId)))
                .orderByDesc(Order::getCreatedAt);
        List<Long> ids = parseCategoryIds(categoryIds);
        if (!ids.isEmpty()) {
            String arguments = IntStream.range(0, ids.size())
                    .mapToObj(i -> "{" + i + "}").collect(Collectors.joining(","));
            w.apply("product_id IN (SELECT id FROM product WHERE category_id IN (" + arguments + "))",
                    ids.toArray());
        }
        Page<Order> page = orderService.page(new Page<>(query.getPageNum(), query.getPageSize()), w);
        var tiers = memberships.find(page.getRecords().stream().map(Order::getUserId).toList());
        // Publish the badge without linking an unclaimed order to the customer's identity.
        page.getRecords().forEach(o -> {
            var tier = tiers.get(o.getUserId());
            o.setCustomerMembership(tier == null ? null : tier.forPlayer());
            o.setSpecInfo(BuyerPrivacy.maskPhone(o.getSpecInfo()));
            o.setGameAccount(null);
            o.setContact(null);o.setRemark(null);o.setExtraFields(null);o.setUserId(null);
            o.setUserPhone(null);o.setUserNickname(null);o.setUserAvatar(null);
            o.setMemberTier(null);o.setMemberDiscountRate(null);o.setMemberDiscountAmount(null);
        });
        return page;
    }

    /** 区分不筛选与无效输入；无效分类列表不静默扩大查询范围。 */
    static List<Long> parseCategoryIds(String categoryIds) {
        if (categoryIds == null || categoryIds.isBlank()) return List.of();
        if (categoryIds.length() > 2000) throw new BusinessException(400, "分类筛选条件过长");
        String[] parts = categoryIds.split(",", -1);
        if (parts.length > 100) throw new BusinessException(400, "分类筛选最多支持 100 项");
        var ids = new LinkedHashSet<Long>();
        for (String part : parts) {
            try {
                long id = Long.parseLong(part.trim());
                if (id <= 0) throw new NumberFormatException();
                ids.add(id);
            } catch (NumberFormatException invalid) {
                throw new BusinessException(400, "分类编号无效");
            }
        }
        return List.copyOf(ids);
    }
}
