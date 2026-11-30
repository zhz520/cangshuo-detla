package com.delta.admin.runtime;

import com.alibaba.druid.pool.DruidDataSource;
import com.delta.admin.runtime.RuntimeOperatorMetrics.State;
import com.delta.common.exception.BusinessException;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantDefinition;
import com.delta.common.tenant.TenantRegistry;
import com.delta.common.tenant.TenantRoutingDataSource;
import com.delta.notification.service.NotificationDeliveryJobs.Channel;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.stream.Collectors;

/** A probe can only be constructed for the already resolved database. There is no caller-supplied tenant/table. */
final class RuntimeStorageProbe {
    private static final String COUNTS = Arrays.stream(State.values())
            .map(state -> "COUNT(CASE WHEN status='" + state.name() + "' THEN 1 END)")
            .collect(Collectors.joining(","));

    private final DataSource source;
    private final JdbcTemplate jdbc;

    private RuntimeStorageProbe(DataSource source) {
        this.source = source;
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(3);
    }

    static RuntimeStorageProbe current(TenantRegistry tenants, DataSource source) {
        if (!tenants.isSharedEnabled()) {
            if (source instanceof TenantRoutingDataSource || TenantContext.currentIdOrNull() != null) {
                throw new BusinessException(503, "巡检数据源模式不一致");
            }
            return new RuntimeStorageProbe(source);
        }
        String id = TenantContext.requireId();
        if (source instanceof TenantRoutingDataSource router
                && tenants.findById(id).filter(TenantDefinition::active).isPresent()) {
            DataSource selected = router.getResolvedDataSources().get(id);
            if (selected != null) return new RuntimeStorageProbe(selected);
        }
        throw new BusinessException(503, "当前租户的巡检数据源不可用");
    }

    RuntimeOperatorMetrics.Counts counts(Channel channel, Instant since, Instant observedAt) {
        // Fixed projection: exactly one numeric row even for empty or malformed queues. Never fetch a status label,
        // delivery error or message from a row. created_at is the common enqueue time, not the failure time.
        // Keep the all-history counts on status alone; only the failed cohort needs creation timestamps.
        String table = channel.table();
        return jdbc.queryForObject("SELECT " + COUNTS + ",COUNT(*),(SELECT COUNT(*) FROM " + table
                + " WHERE status='FAILED' AND created_at BETWEEN ? AND ?) FROM " + table,
                (rs, row) -> {
                    Map<State, Long> states = new EnumMap<>(State.class);
                    long known = 0;
                    int index = 1;
                    for (State state : State.values()) {
                        long count = rs.getLong(index++);
                        states.put(state, count);
                        known += count;
                    }
                    long other = rs.getLong(index++) - known;
                    return new RuntimeOperatorMetrics.Counts(Map.copyOf(states), other,
                            states.get(State.PENDING) + states.get(State.RETRY), rs.getLong(index));
                }, Timestamp.from(since), Timestamp.from(observedAt));
    }

    RuntimeOperatorMetrics.Pool pool() {
        // Never borrow a connection to measure the pool, enumerate other pools or serialize a pool object.
        if (source instanceof DruidDataSource pool && pool.isInited() && !pool.isClosed()) {
            return new RuntimeOperatorMetrics.Pool(pool.getActiveCount(), pool.getPoolingCount(), pool.getMaxActive());
        }
        if (source instanceof HikariDataSource pool && !pool.isClosed()) {
            var bean = pool.getHikariPoolMXBean();
            if (bean != null) {
                return new RuntimeOperatorMetrics.Pool(bean.getActiveConnections(), bean.getIdleConnections(),
                        pool.getMaximumPoolSize());
            }
        }
        return null;
    }
}
