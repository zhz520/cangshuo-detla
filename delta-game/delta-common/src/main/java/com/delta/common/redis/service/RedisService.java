package com.delta.common.redis.service;

import lombok.RequiredArgsConstructor;
import com.delta.common.tenant.TenantKeyEncoder;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import java.util.concurrent.TimeUnit;

/** 对业务缓存和短锁统一加租户命名空间，调用者只传业务键。 */
@Service
@RequiredArgsConstructor
public class RedisService {
    private final RedisTemplate<String, Object> redisTemplate;
    private final TenantKeyEncoder tenantKeys;
    private final ThreadLocal<java.util.Map<String,String>> ownedLocks=ThreadLocal.withInitial(java.util.HashMap::new);

    public void set(String key, Object value) { redisTemplate.opsForValue().set(tenantKeys.key(key), value); }
    public void set(String key, Object value, long timeout, TimeUnit unit) { redisTemplate.opsForValue().set(tenantKeys.key(key), value, timeout, unit); }
    public Object get(String key) { return redisTemplate.opsForValue().get(tenantKeys.key(key)); }
    public Boolean delete(String key) { return redisTemplate.delete(tenantKeys.key(key)); }
    public Boolean hasKey(String key) { return redisTemplate.hasKey(tenantKeys.key(key)); }
    public Long increment(String key) { return redisTemplate.opsForValue().increment(tenantKeys.key(key)); }
    public void expire(String key, long timeout, TimeUnit unit) { redisTemplate.expire(tenantKeys.key(key), timeout, unit); }

    // Aliases used by SysConfigServiceImpl
    @SuppressWarnings("unchecked")
    public <T> T getCacheObject(String key) { return (T) redisTemplate.opsForValue().get(tenantKeys.key(key)); }
    public Object getAndDelete(String key) { return redisTemplate.opsForValue().getAndDelete(tenantKeys.key(key)); }
    public <T> void setCacheObject(String key, T value, Long timeout, TimeUnit unit) { redisTemplate.opsForValue().set(tenantKeys.key(key), value, timeout, unit); }
    public void deleteObject(String key) { redisTemplate.delete(tenantKeys.key(key)); }

    /** Compare the stored session and retain its original expiry; never recreate an expired key. */
    public boolean replaceKeepingExpiry(String key, Object expected, Object next) {
        var cas = new org.springframework.data.redis.core.script.DefaultRedisScript<Long>(
                "if redis.call('get',KEYS[1])==ARGV[1] then redis.call('set',KEYS[1],ARGV[2],'KEEPTTL'); return 1 end; return 0", Long.class);
        return Long.valueOf(1).equals(redisTemplate.execute(cas, java.util.List.of(tenantKeys.key(key)), expected, next));
    }

    public boolean tryLock(String key, long timeout, TimeUnit unit) {
        String namespaced = tenantKeys.key(key);
        String owner=java.util.UUID.randomUUID().toString();
        Boolean result = redisTemplate.opsForValue().setIfAbsent(namespaced, owner, timeout, unit);
        if(Boolean.TRUE.equals(result)) ownedLocks.get().put(namespaced,owner);
        return Boolean.TRUE.equals(result);
    }
    /** 只释放本线程记录且仍属于自身的锁，避免超时后删掉后来持有者的锁。 */
    public void unlock(String key) {
        String namespaced = tenantKeys.key(key);
        String owner=ownedLocks.get().remove(namespaced);
        if(owner!=null) redisTemplate.execute(new org.springframework.data.redis.core.script.DefaultRedisScript<Long>(
                "if redis.call('get',KEYS[1]) == ARGV[1] then return redis.call('del',KEYS[1]) else return 0 end",Long.class),java.util.List.of(namespaced),owner);
        if(ownedLocks.get().isEmpty()) ownedLocks.remove();
    }
}
