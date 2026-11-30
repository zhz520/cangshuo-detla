package com.delta.common.job.task;

import com.delta.common.mapper.ScheduledTaskMapper;
import com.delta.common.tenant.LeasedTenantJobs;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;


@Slf4j
@Component
@RequiredArgsConstructor
public class StatisticsTask {
    private final ScheduledTaskMapper scheduledTaskMapper;
    private final LeasedTenantJobs jobs;

    @Scheduled(cron = "0 0 1 * * ?")
    public void execute() {
        jobs.run("statistics-daily", this::executeForTenant);
    }

    private void executeForTenant() {
        try {
            // 计算前一天统计指标并写入statistics_daily
            scheduledTaskMapper.insertDailyStatistics();
            log.info("每日统计预计算任务完成");
        } catch (Exception e) {
            LeasedTenantJobs.itemFailed();
            log.error("每日统计任务异常", e);
        }
    }
}
