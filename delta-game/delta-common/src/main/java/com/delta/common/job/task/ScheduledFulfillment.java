package com.delta.common.job.task;

import com.delta.common.exception.BusinessException;
import com.delta.common.order.OrderLifecycleGuard;
import com.delta.common.tenant.LeasedTenantJobs;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** One candidate, one transaction. Only a denial from the guard is a normal skip. */
@Component
@Slf4j
public class ScheduledFulfillment {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    ScheduledFulfillment(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 逐单开启新事务检查履约条件，跳过有阻断退款或未结投诉的订单；单笔写入失败单独回滚。 */
    void run(Long orderId, Runnable write) {
        run(orderId, write, false);
    }

    void runUnbooked(Long orderId, Runnable write) {
        run(orderId, write, true);
    }

    private void run(Long orderId, Runnable write, boolean unbooked) {
        LeasedTenantJobs.checkpoint();
        try {
            transaction.executeWithoutResult(tx -> {
                try {
                    OrderLifecycleGuard.requireFulfillable(jdbc, orderId);
                    if (unbooked) OrderLifecycleGuard.requireUnbookedFulfillment(jdbc, orderId);
                } catch (BusinessException blocked) {
                    return;
                }
                write.run();
            });
        } catch (RuntimeException failure) {
            LeasedTenantJobs.itemFailed();
            log.error("订单 {} 定时履约失败，已回滚本单", orderId, failure);
        }
    }
}
