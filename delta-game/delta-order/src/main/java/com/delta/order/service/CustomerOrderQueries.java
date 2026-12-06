package com.delta.order.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderPlayer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class CustomerOrderQueries {
    private final OrderService orderService;
    private final OrderPlayerService orderPlayerService;
    private final CrossModuleMapper crossModuleMapper;

    public R<Page<Order>> myOrders(PageQuery query, String status) {
        Long userId = SecurityUtils.getUserId();
        java.util.ArrayList<Long> owners = new java.util.ArrayList<>();
        owners.add(userId);
        if ("USER".equals(SecurityUtils.getUserType())) {
            owners.addAll(crossModuleMapper.selectLinkedGuestUserIds(userId));
        }
        LambdaQueryWrapper<Order> wrapper = new LambdaQueryWrapper<Order>()
                .in(Order::getUserId, owners)
                .eq(status != null && !status.isEmpty(), Order::getStatus, status)
                .orderByDesc(Order::getCreatedAt);
        Page<Order> page = orderService.page(new Page<>(query.getPageNum(), query.getPageSize()), wrapper);
        orderService.enrichOrderMetadata(page.getRecords());
        fillPlayerInfo(page.getRecords());
        return R.ok(page);
    }

    public R<Order> detail(Long id) {
        Order order = orderService.getById(id);
        requireOwner(order);
        if (order != null) {
            orderService.enrichOrderMetadata(List.of(order));
            fillPlayerInfo(List.of(order));
            if (order.getUserId() != null) {
                order.setUserNickname(crossModuleMapper.selectUserNickname(order.getUserId()));
                order.setUserAvatar(crossModuleMapper.selectUserAvatar(order.getUserId()));
            }
            // 填充队友信息
            fillTeammates(order);
        }
        return R.ok(order);
    }

    private void fillPlayerInfo(java.util.List<Order> orders) {
        if (orders == null) return;
        boolean signedInCustomer = "USER".equals(SecurityUtils.getUserType());
        for (Order o : orders) {
            if (o.getPlayerId() != null) {
                o.setPlayerName(crossModuleMapper.selectPlayerNickname(o.getPlayerId()));
                o.setPlayerAvatar(crossModuleMapper.selectPlayerAvatar(o.getPlayerId()));
                if (signedInCustomer) {
                    Long playerUserId = crossModuleMapper.selectPublicUserIdByPlayerId(o.getPlayerId());
                    if (playerUserId != null) o.setPlayerUserId(playerUserId.toString());
                }
            }
        }
    }

    private void fillTeammates(Order order) {
        // 只返回 TEAMMATE 角色，不包含 PRIMARY（主打手）
        List<OrderPlayer> teammates = orderPlayerService.list(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<OrderPlayer>()
                        .eq(OrderPlayer::getOrderId, order.getId())
                        .eq(OrderPlayer::getRole, "TEAMMATE")
                        .orderByAsc(OrderPlayer::getCreatedAt));
        if (teammates != null) {
            for (OrderPlayer op : teammates) {
                op.setNickname(crossModuleMapper.selectPlayerNickname(op.getPlayerId()));
                op.setAvatar(crossModuleMapper.selectPlayerAvatar(op.getPlayerId()));
            }
        }
        order.setTeammates(teammates);
    }

    public void requireOwner(Order order) {
        if(order==null) throw new com.delta.common.exception.BusinessException(404,"订单不存在");
        Long actorId=SecurityUtils.getUserId();
        boolean linked="USER".equals(SecurityUtils.getUserType())
                && crossModuleMapper.countGuestLink(actorId,order.getUserId())>0;
        if(!actorId.equals(order.getUserId()) && !linked)
            throw new com.delta.common.exception.BusinessException(404,"订单不存在");
    }
}
