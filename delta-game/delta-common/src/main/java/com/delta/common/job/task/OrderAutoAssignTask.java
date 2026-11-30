package com.delta.common.job.task;

import com.delta.common.domain.OrderCapacity;
import com.delta.common.mapper.ScheduledTaskMapper;
import com.delta.common.redis.service.RedisService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@RequiredArgsConstructor
public class OrderAutoAssignTask {
    private final RedisService redisService;
    private final ScheduledTaskMapper scheduledTaskMapper;
    private final com.delta.common.mapper.OrderCapacityMapper capacity;
    private final com.delta.common.mapper.CrossModuleMapper players;
    private final org.springframework.transaction.PlatformTransactionManager transactions;

    public void execute() {
        if (!redisService.tryLock("lock:task:order_assign", 2, TimeUnit.MINUTES)) return;
        try {
            // 查询PAID状态且超过10分钟未被接单的订单
            List<Map<String, Object>> orders = scheduledTaskMapper.selectUnassignedOrders();
            int maxActive = OrderCapacity.limit(scheduledTaskMapper.selectConfigValue(OrderCapacity.KEY));
            var tx = new org.springframework.transaction.support.TransactionTemplate(transactions);
            tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
            for (Map<String, Object> order : orders) {
                Long orderId = ((Number) order.get("id")).longValue();
                Number level=(Number)order.get("requested_player_level_id");
                tx.executeWithoutResult(status -> {
                    if (capacity.lockUnassigned(orderId)==null) return;
                    Long playerId=capacity.autoCandidate(orderId,maxActive,level==null?null:level.intValue());
                    if (playerId==null || players.lockActivePlayer(playerId)==null ||
                            players.countActivePlayerOrders(playerId)>=maxActive) return;
                    int affected = scheduledTaskMapper.assignOrderToPlayer(orderId, playerId);
                    if (affected > 0) {
                        // 记录order_progress
                        scheduledTaskMapper.insertOrderProgress(orderId, "PAID", "ASSIGNED", "系统自动指派打手");
                        // 通知打手
                        scheduledTaskMapper.insertSystemNotification("PLAYER", playerId, "新指派订单", "您有一笔新的指派订单，请确认", "ORDER", orderId);
                        log.info("自动指派订单{}给打手{}", orderId, playerId);
                    }
                });
            }
        } catch (Exception e) {
            log.error("订单自动分配任务异常", e);
        } finally { redisService.unlock("lock:task:order_assign"); }
    }
}
