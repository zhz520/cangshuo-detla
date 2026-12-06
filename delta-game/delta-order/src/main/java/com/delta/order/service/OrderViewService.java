package com.delta.order.service;

import com.delta.common.mapper.CrossModuleMapper;
import com.delta.common.mapper.StatsMapper;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderPlayer;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/** Enriches order views with user/player/CS display data and spending rank. */
@Service
@RequiredArgsConstructor
public class OrderViewService {
    private final CrossModuleMapper crossModuleMapper;
    private final StatsMapper statsMapper;
    private final JdbcTemplate jdbc;
    private final com.delta.common.membership.CustomerMembershipQuery memberships;

    public void enrichStaffOrders(List<Order> orders, boolean fallbackNames) {
        var tiers = memberships.find(orders.stream().map(Order::getUserId).toList());
        for (Order order : orders) {
            enrichOrder(order, fallbackNames);
            order.setCustomerMembership(tiers.get(order.getUserId()));
        }
    }

    public void enrichOrder(Order order, boolean fallbackNames) {
        if (order.getUserId() != null) {
            String nickname = crossModuleMapper.selectUserNickname(order.getUserId());
            order.setUserNickname(fallbackNames && (nickname == null || nickname.isEmpty()) ? "用户" + order.getUserId() : nickname);
            order.setUserAvatar(crossModuleMapper.selectUserAvatar(order.getUserId()));
            order.setUserPhone(crossModuleMapper.selectUserPhone(order.getUserId()));
        }
        if (order.getPlayerId() != null) {
            String nickname = crossModuleMapper.selectPlayerNickname(order.getPlayerId());
            order.setPlayerName(fallbackNames && (nickname == null || nickname.isEmpty()) ? "接单员" + order.getPlayerId() : nickname);
            order.setPlayerAvatar(crossModuleMapper.selectPlayerAvatar(order.getPlayerId()));
        }
        fillCs(order);
        fillMetadata(order);
    }

    public void fillMetadata(Order order) {
        if (order == null || order.getId() == null) return;
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT addon_info, addon_amount, preferred_time, batch_no FROM `order` WHERE id=?",
                    order.getId());
            if (rows != null && !rows.isEmpty()) {
                Map<String, Object> row = rows.get(0);
                Object info = row.get("addon_info");
                if (info != null) order.setAddonInfo(String.valueOf(info));
                Object amt = row.get("addon_amount");
                if (amt instanceof java.math.BigDecimal bd) order.setAddonAmount(bd);
                Object pt = row.get("preferred_time");
                if (pt != null) order.setPreferredTime(String.valueOf(pt));
                Object bn = row.get("batch_no");
                if (bn != null) order.setBatchNo(String.valueOf(bn));
            }
        } catch (org.springframework.dao.DataAccessException ignored) {
        }
    }

    public Integer playerLevel(long playerId) {
        return crossModuleMapper.selectPlayerLevel(playerId);
    }

    public void fillBuyerNameAndAvatar(Order order) {
        order.setUserNickname(crossModuleMapper.selectUserNickname(order.getUserId()));
        order.setUserAvatar(crossModuleMapper.selectUserAvatar(order.getUserId()));
    }

    public void enrichTeammate(OrderPlayer teammate) {
        teammate.setNickname(crossModuleMapper.selectPlayerNickname(teammate.getPlayerId()));
        teammate.setAvatar(crossModuleMapper.selectPlayerAvatar(teammate.getPlayerId()));
    }

    public void fillCs(Order order) {
        try {
            List<Long> rows = jdbc.queryForList("SELECT cs_id FROM `order` WHERE id=?", Long.class, order.getId());
            if (rows != null && !rows.isEmpty()) {
                order.setCsId(rows.get(0));
                if (rows.get(0) != null) order.setCsName(crossModuleMapper.selectAdminNickname(rows.get(0)));
            }
        } catch (org.springframework.dao.DataAccessException ignored) {
        }
    }

    public List<Map<String, Object>> spendingRank(int limit) {
        return statsMapper.userSpendingRank(Math.min(limit, 200));
    }
}
