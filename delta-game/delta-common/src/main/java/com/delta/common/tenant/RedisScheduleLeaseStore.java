package com.delta.common.tenant;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import java.time.Duration;
import java.util.List;

/** 续约和释放都校验租约持有者，防止旧任务改动后续持有者的租约。 */
@Component
@RequiredArgsConstructor
public class RedisScheduleLeaseStore implements ScheduleLeaseStore {
    private final StringRedisTemplate redis;
    private static final DefaultRedisScript<Long> RENEW = new DefaultRedisScript<>(
            "if redis.call('get',KEYS[1])==ARGV[1] then return redis.call('pexpire',KEYS[1],ARGV[2]) else return 0 end", Long.class);
    private static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>(
            "if redis.call('get',KEYS[1])==ARGV[1] then return redis.call('del',KEYS[1]) else return 0 end", Long.class);

    public boolean acquire(String key, String owner, Duration ttl) {
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, owner, ttl));
    }
    public boolean renew(String key, String owner, Duration ttl) {
        return Long.valueOf(1).equals(redis.execute(RENEW, List.of(key), owner, Long.toString(ttl.toMillis())));
    }
    public boolean release(String key, String owner) {
        return Long.valueOf(1).equals(redis.execute(RELEASE, List.of(key), owner));
    }
}
