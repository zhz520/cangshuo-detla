package com.delta.order.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.delta.common.exception.BusinessException;
import com.delta.common.order.OrderLifecycleGuard;
import com.delta.order.entity.Order;
import java.util.Arrays;
import java.util.stream.Collectors;

/** The exact same predicates label and filter staff rows, before pagination and inside the caller's CS scope. */
public enum StaffOrderExceptions {
    // A completed refund still blocks fulfillment, but no longer needs refund follow-up.
    REFUND_HOLD("EXISTS (SELECT 1 FROM refund_request r WHERE r.order_id=`order`.id AND ("
            + OrderLifecycleGuard.BLOCKING_REFUND + ") AND r.status <> 'REFUNDED')"),
    REFUND_IN_SERVICE("`order`.status IN ('ASSIGNED','ACCEPTED','WAITING_TEAMMATE','IN_PROGRESS','COMPLETED')"
            + " AND EXISTS (SELECT 1 FROM refund_request r WHERE r.order_id=`order`.id"
            + " AND r.status IN ('REQUESTED','CS_REVIEWING','CS_REVIEWED'))"),
    UNSETTLED_CONFIRMED("`order`.status IN ('CONFIRMED','REVIEWED') AND COALESCE(`order`.settled,0)=0"),
    REFUND_FAILED("EXISTS (SELECT 1 FROM refund_request r WHERE r.order_id=`order`.id AND r.status='FAILED')"),
    REFUNDED_IN_SERVICE("`order`.status IN ('PAID','ASSIGNED','ACCEPTED','WAITING_TEAMMATE','IN_PROGRESS','COMPLETED','CONFIRMED','REVIEWED')"
            + " AND EXISTS (SELECT 1 FROM payment p WHERE p.order_id=`order`.id AND p.biz_type='ORDER' AND p.status='REFUNDED')"),
    MISSING_PLAYER("`order`.status IN ('ASSIGNED','ACCEPTED','WAITING_TEAMMATE','IN_PROGRESS','COMPLETED','CONFIRMED','REVIEWED')"
            + " AND `order`.player_id IS NULL"),
    RECOVERY_PENDING("EXISTS (SELECT 1 FROM player_refund_recovery d WHERE d.order_id=`order`.id AND d.remaining>0)");

    private final String predicate;
    StaffOrderExceptions(String predicate) { this.predicate = predicate; }

    public static LambdaQueryWrapper<Order> listQuery(String exceptionType) {
        // 同一组条件同时生成展示标签与分页前的筛选结果；标签不是订单生命周期状态。
        String marks = Arrays.stream(values())
                .map(flag -> "CASE WHEN (" + flag.predicate + ") THEN '" + flag.name() + "' END")
                .collect(Collectors.joining(","));
        var query = new QueryWrapper<Order>().select(TableInfoHelper.getTableInfo(Order.class).getAllSqlSelect(),
                "CONCAT_WS(','," + marks + ") AS exceptionCodes");
        if (exceptionType != null && !exceptionType.isBlank()) {
            if ("ANY".equals(exceptionType)) {
                query.apply(Arrays.stream(values()).map(flag -> "(" + flag.predicate + ")")
                        .collect(Collectors.joining(" OR ", "(", ")")));
            } else {
                var flag = Arrays.stream(values()).filter(f -> f.name().equals(exceptionType)).findFirst()
                        .orElseThrow(() -> new BusinessException(400, "未知订单异常分类"));
                query.apply(flag.predicate);
            }
        }
        return query.lambda();
    }
}
