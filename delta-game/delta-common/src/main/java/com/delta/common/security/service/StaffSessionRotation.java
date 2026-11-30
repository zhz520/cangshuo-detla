package com.delta.common.security.service;

import com.delta.common.tenant.TenantKeyEncoder;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import java.util.List;

/** One winner per generation. Concurrent renewals receive the winner, never a second session. */
@Service
@RequiredArgsConstructor
public class StaffSessionRotation {
    private final RedisTemplate<String,Object> redis;
    private final TenantKeyEncoder tenantKeys;

    private static final DefaultRedisScript<String> ROTATE = new DefaultRedisScript<>("""
            if redis.call('exists',KEYS[1]) == 0 then return nil end
            local current = redis.call('get',KEYS[2])
            if not current then return nil end
            if current ~= ARGV[1] then
                if redis.call('get',KEYS[3]) == ARGV[1] then return current end
                return nil
            end
            local requested = tonumber(ARGV[3]) * 1000 + tonumber(ARGV[4])
            if requested == 0 then return current end
            local ttl = math.min(redis.call('pttl',KEYS[1]), requested)
            if ttl <= 0 then return nil end
            redis.call('psetex',KEYS[3],math.min(ttl,30000),current)
            redis.call('psetex',KEYS[2],ttl,ARGV[2])
            return ARGV[2]
            """, String.class);

    String rotate(String key, String expected, String candidate, long ttlMillis, boolean due) {
        String root = tenantKeys.key(key);
        return redis.execute(ROTATE, List.of(root, root + ":current", root + ":previous"),
                expected, candidate, due ? Math.toIntExact(ttlMillis / 1000) : 0, due ? (int)(ttlMillis % 1000) : 0);
    }
}
