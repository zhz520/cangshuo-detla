package com.delta.common.tenant;

import java.time.Duration;

/** Atomic operations on one fully qualified schedule key. No thread-local ownership. */
public interface ScheduleLeaseStore {
    boolean acquire(String key, String owner, Duration ttl);
    boolean renew(String key, String owner, Duration ttl);
    boolean release(String key, String owner);
}
