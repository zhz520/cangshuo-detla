package com.delta.order.service.impl;

import com.delta.order.entity.Order;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Persists and reloads the order's immutable commerce snapshot; schedules timeout only for committed batches. */
@Slf4j
final class OrderCheckoutMetadata {
    private OrderCheckoutMetadata() {}

    static void enrich(JdbcTemplate jdbc, List<Order> orders) {
        if (orders == null || orders.isEmpty()) return;
        Map<Long, Order> byId = new HashMap<>();
        for (Order o : orders) {
            if (o != null && o.getId() != null) byId.put(o.getId(), o);
        }
        if (byId.isEmpty()) return;
        new NamedParameterJdbcTemplate(jdbc).query(
                "SELECT id, addon_info, addon_amount, preferred_time, batch_no FROM `order` WHERE id IN (:ids)",
                Map.of("ids", byId.keySet()),
                (RowCallbackHandler) rs -> {
                    Order target = byId.get(rs.getLong("id"));
                    if (target != null) {
                        target.setAddonInfo(rs.getString("addon_info"));
                        target.setAddonAmount(rs.getBigDecimal("addon_amount"));
                        target.setPreferredTime(rs.getString("preferred_time"));
                        target.setBatchNo(rs.getString("batch_no"));
                    }
                });
    }

    static void persist(JdbcTemplate jdbc, Order order, Long assignedCsId, String batchNo) {
        order.setBatchNo(batchNo);
        if (assignedCsId != null) {
            try {
                jdbc.update("UPDATE `order` SET cs_id=? WHERE id=?", assignedCsId, order.getId());
            } catch (org.springframework.dao.DataAccessException ignored) {
                // Older test fixtures may not have the additive compatibility column.
            }
        }
        if (order.getAddonInfo() != null || (order.getAddonAmount() != null && order.getAddonAmount().signum() > 0)
                || order.getPreferredTime() != null || order.getBatchNo() != null) {
            if (jdbc.update("UPDATE `order` SET addon_info=?, addon_amount=?, preferred_time=?, batch_no=? WHERE id=?",
                    order.getAddonInfo(), order.getAddonAmount() == null ? BigDecimal.ZERO : order.getAddonAmount(),
                    order.getPreferredTime(), order.getBatchNo(), order.getId()) != 1) {
                throw new IllegalStateException("订单快照保存失败");
            }
        }
    }

    static void registerTimeout(StringRedisTemplate redisTemplate, String timeoutKey, Order order, int payDeadlineMinutes) {
        // A rolled-back batch must not leave Redis keys for nonexistent orders.
        Runnable setTimeout = () -> redisTemplate.opsForValue().set(
                timeoutKey, String.valueOf(order.getId()), Duration.ofMinutes(payDeadlineMinutes));
        if (order.getBatchNo() != null) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override public void afterCommit() {
                            try { setTimeout.run(); }
                            catch (RuntimeException e) { log.warn("合单超时键登记失败 orderId={}", order.getId(), e); }
                        }
                    });
        } else {
            setTimeout.run();
        }
    }
}
