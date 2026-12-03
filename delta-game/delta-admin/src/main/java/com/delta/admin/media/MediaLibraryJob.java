package com.delta.admin.media;

import com.delta.common.tenant.TenantRegistry;
import com.delta.common.tenant.TenantScheduler;
import com.delta.common.exception.BusinessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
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
        maintain("inventory");
    }

    @Scheduled(cron = "${file.media.daily-cron:0 10 4 * * *}", zone = "Asia/Shanghai")
    public void daily() { maintain("daily"); }

    private void maintain(String action) {
        TenantScheduler.runLocal("media-library-" + action, tenants, () -> {
            try {
                if ("daily".equals(action)) maintenance.daily();
                else maintenance.start(action);
            } catch (BusinessException busy) {
                if (busy.getCode() != 409 && busy.getCode() != 429) throw busy;
            }
        });
    }
}
