package com.delta.admin.tenant;

import com.delta.common.tenant.*;
import static org.mockito.Mockito.mock;

/** Only for business fixtures; cross-client ownership is tested separately against real Redis. */
public final class LocalScheduledFixture {
    private LocalScheduledFixture() {}
    public static LeasedTenantJobs single() {
        return single(mock(ScheduleLeaseStore.class, invocation -> true));
    }
    public static LeasedTenantJobs single(ScheduleLeaseStore store) {
        return new LeasedTenantJobs(new TenantRegistry(new TenantProperties()), store, event -> {}, "fixture", 30000, 900000);
    }
}
