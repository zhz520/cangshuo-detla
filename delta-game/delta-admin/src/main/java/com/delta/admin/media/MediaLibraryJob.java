package com.delta.admin.media;

import com.delta.common.tenant.TenantRegistry;
import com.delta.common.tenant.TenantScheduler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Slf4j
class MediaLibraryJob {
    private final TenantRegistry tenants;
    private final MediaMaintenance maintenance;

    MediaLibraryJob(TenantRegistry tenants, MediaMaintenance maintenance) {
        this.tenants = tenants;
        this.maintenance = maintenance;
    }

    @Scheduled(fixedDelayString = "${file.media.inventory-delay-ms:300000}",
            initialDelayString = "${file.media.inventory-initial-delay-ms:15000}")
    public void inventory() {
        TenantScheduler.runLocal("media-library-inventory", tenants, () -> maintenance.run("inventory"));
    }

    @Scheduled(cron = "${file.media.cleanup-cron:0 15,25,35,45,55 4 * * *}", zone = "Asia/Shanghai")
    public void cleanup() { maintain("cleanup"); }

    @Scheduled(cron = "${file.media.compress-cron:0 10,20,30,40,50 4 * * *}", zone = "Asia/Shanghai")
    public void compress() { maintain("compress"); }

    private void maintain(String action) {
        TenantScheduler.runLocal("media-library-" + action, tenants, () -> {
            var report = maintenance.run(action);
            log.info("媒体维护: action={}, compressed={}, deleted={}, skipped={}, backlog={}",
                    action, report.compressed(), report.deleted(), report.skipped(), report.more());
        });
    }
}
