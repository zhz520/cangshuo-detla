package com.delta.common.security.service;

import com.delta.common.constant.CacheConstants;
import com.delta.common.redis.service.RedisService;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** 登录凭证必须对应当前租户中的会话和账户状态；签名有效不代表会话仍有效。 */
@Slf4j
@Service
public class TokenService {
    @Value("${jwt.secret}")
    private String secret;
    @Value("${jwt.expiration:86400000}")
    private long expiration;
    @Autowired
    private RedisService redisService;
    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired(required = false)
    private TenantProperties tenantProperties;

    @Value("${jwt.staff-session.max-seconds:1209600}")
    private long staffMaxSeconds = 1209600;
    @Value("${jwt.staff-session.idle-seconds:604800}")
    private long staffIdleSeconds = 604800;

    private static boolean staff(String type) {
        return "ADMIN".equals(type) || "CS".equals(type);
    }

    public String createToken(Long userId, com.delta.common.enums.UserTypeEnum userTypeEnum) {
        return createToken(userId, userTypeEnum.getCode());
    }

    public String createToken(Long userId, String userType) {
        String tenantId = TenantContext.currentIdOrNull();
        if (sharedMode() && tenantId == null) {
            throw new com.delta.common.exception.BusinessException(503, "租户上下文不可用，无法登录");
        }
        String stamp = accountStamp(userId, userType);
        if (stamp == null) throw new com.delta.common.exception.BusinessException(401, "账号不可用");
        String uuid = UUID.randomUUID().toString().replace("-", "");
        // 存入Redis
        Map<String, Object> userContext = new HashMap<>();
        userContext.put("userId", userId);
        userContext.put("userType", userType);
        userContext.put("accountStamp", stamp);
        if (tenantId != null) userContext.put("tenantId", tenantId);
        long now = System.currentTimeMillis();
        if (staff(userType)) {
            long absolute = Math.addExact(now, Math.multiplyExact(staffMaxSeconds, 1000L));
            long idle = idleMillis();
            if (absolute <= now || idle <= 0) throw new IllegalStateException("工作人员会话配置无效");
            userContext.put("staffDeadline", absolute);
            String key = CacheConstants.LOGIN_TOKEN_KEY + uuid;
            redisService.set(key, userContext, absolute - now, TimeUnit.MILLISECONDS);
            redisService.set(key + ":current", Long.toString(now), Math.min(idle, absolute - now), TimeUnit.MILLISECONDS);
            return staffToken(uuid, now, userContext);
        }
        redisService.set(CacheConstants.LOGIN_TOKEN_KEY + uuid, userContext,
                CacheConstants.TOKEN_EXPIRE, TimeUnit.MINUTES);
        return signed(uuid, userContext, now, now + expiration, null);
    }

    private long idleMillis() {
        return Math.multiplyExact(staffIdleSeconds, 1000L);
    }

    private String staffToken(String family, long generation, Map<String, Object> context) {
        long absolute = ((Number) context.get("staffDeadline")).longValue();
        long expires = Math.min(absolute, Math.addExact(generation, idleMillis()));
        // Once the last idle window reaches the hard deadline, further rotations cannot extend it.
        long renewAt = expires == absolute ? absolute : generation + Math.min(300_000L, idleMillis() / 4);
        return signed(family + "." + generation, context, generation, expires, renewAt);
    }

    private String signed(String ref, Map<String,Object> context, long issued, long expires, Long renewAt) {
        var builder = Jwts.builder().claim("userId", context.get("userId")).claim("userType", context.get("userType"))
                .claim("uuid", ref);
        if (context.get("tenantId") != null) builder.claim("tenantId", context.get("tenantId"));
        if (renewAt != null) builder.claim("renewAt", renewAt);
        return builder.issuedAt(new Date(issued)).expiration(new Date(expires)).signWith(getKey()).compact();
    }

    public Claims parseToken(String token) {
        try {
            return Jwts.parser().verifyWith(getKey()).build().parseSignedClaims(token).getPayload();
        } catch (Exception e) {
            log.debug("Token解析失败: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    public String getToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (StringUtils.hasText(header) && header.startsWith("Bearer ")) {
            return header.substring(7);
        }
        return null;
    }

    /** 查询会话时核对租户、员工有效代次和账号指纹，账号状态变更后撤销原会话。 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> getUserContext(String uuid) {
        if (uuid == null) return null;
        int dot = uuid.indexOf('.');
        String family = dot < 0 ? uuid : uuid.substring(0, dot);
        String key = CacheConstants.LOGIN_TOKEN_KEY + family;
        Object obj = redisService.get(key);
        if (obj instanceof Map<?, ?> context && context.get("userId") instanceof Number id
                && context.get("userType") instanceof String type) {
            if (!tenantMatches((String) context.get("tenantId"))) {
                return null;
            }
            if (staff(type)) {
                if (dot < 0 || !(context.get("staffDeadline") instanceof Number deadline)
                        || deadline.longValue() <= System.currentTimeMillis()) return null;
                String generation = uuid.substring(dot + 1);
                Object active = redisService.get(key + ":current");
                if (active == null || (!generation.equals(active)
                        && !generation.equals(redisService.get(key + ":previous")))) return null;
            } else if (dot >= 0) return null;
            String current = accountStamp(id.longValue(), type);
            if (current != null && current.equals(context.get("accountStamp"))) return (Map<String, Object>) obj;
            removeToken(uuid);
        }
        return null;
    }

    public void removeToken(String uuid) {
        if (uuid == null || uuid.isBlank()) return;
        int dot = uuid.indexOf('.');
        redisService.delete(CacheConstants.LOGIN_TOKEN_KEY + (dot < 0 ? uuid : uuid.substring(0, dot)));
    }

    public void revoke(String token) {
        if (token == null || token.isBlank()) return;
        Claims claims = parseToken(token);
        if (claims != null && tenantMatches(claims.get("tenantId", String.class))) removeToken(claims.get("uuid", String.class));
    }

    public Map<String, Object> authenticate(String token) {
        Claims claims=parseToken(token);
        if(claims==null) return null;
        if (!tenantMatches(claims.get("tenantId", String.class))) return null;
        Map<String,Object> context=getUserContext(claims.get("uuid",String.class));
        if(context==null || !String.valueOf(context.get("userId")).equals(String.valueOf(claims.get("userId")))
                || !context.get("userType").equals(claims.get("userType"))) return null;
        return context;
    }

    /** 续期只轮换现有员工会话的代次，不能延长会话的绝对期限。 */
    public String refreshStaff(String token, StaffSessionRotation staffRotation) {
        Claims claims = parseToken(token);
        if (claims == null || !staff(claims.get("userType", String.class))
                || !tenantMatches(claims.get("tenantId", String.class))) throw expired();
        String ref = claims.get("uuid", String.class);
        Map<String,Object> context = getUserContext(ref);
        if (context == null || !context.get("userType").equals(claims.get("userType"))
                || !String.valueOf(context.get("userId")).equals(String.valueOf(claims.get("userId")))) throw expired();
        int dot = ref.indexOf('.');
        String family = ref.substring(0, dot);
        long now = System.currentTimeMillis();
        long remaining = ((Number) context.get("staffDeadline")).longValue() - now;
        if (remaining <= 0) throw expired();
        String key = CacheConstants.LOGIN_TOKEN_KEY + family;
        String generation = ref.substring(dot + 1);
        long renewAt = claims.get("renewAt", Number.class).longValue();
        String next = staffRotation.rotate(key, generation, Long.toString(now),
                Math.min(idleMillis(), remaining), now >= renewAt);
        if (next == null) throw expired();
        return staffToken(family, Long.parseLong(next), context);
    }

    private static com.delta.common.exception.BusinessException expired() {
        return new com.delta.common.exception.BusinessException(401, "登录已失效，请重新登录");
    }

    private boolean sharedMode() {
        return tenantProperties != null && tenantProperties.isEnabled();
    }

    private boolean tenantMatches(String tokenTenant) {
        String requestTenant = TenantContext.currentIdOrNull();
        if (sharedMode()) return requestTenant != null && requestTenant.equals(tokenTenant);
        return requestTenant == null && tokenTenant == null;
    }

    private String accountStamp(Long id, String type) {
        if(id==null || type==null) return null;
        String table=switch(type) {case "USER","GUEST" -> "`user`";case "PLAYER" -> "player";case "ADMIN","CS" -> "admin";default -> null;};
        if(table==null) return null;
        String query = staff(type)
                ? "SELECT a.status,a.role,a.password,a.phone,a.auth_version,r.code AS assigned_role,r.permissions AS role_grants "
                    + "FROM admin a LEFT JOIN staff_role_member m ON m.admin_id=a.id "
                    + "JOIN staff_role r ON r.code=COALESCE(m.role_code,CASE WHEN UPPER(TRIM(a.role))='CS' THEN 'CS' ELSE 'ADMIN' END) AND r.enabled=1 "
                    + "WHERE a.id=? AND a.deleted=0 AND (a.lock_time IS NULL OR a.lock_time<=CURRENT_TIMESTAMP)"
                : "SELECT * FROM "+table+" WHERE id=? AND deleted=0";
        var rows=jdbc.queryForList(query,id);
        if(rows.size()!=1) return null;
        var row=rows.get(0);
        if("PLAYER".equals(type) ? !"ACTIVE".equals(row.get("status")) : !"1".equals(String.valueOf(row.get("status")))) return null;
        boolean guestRow="1".equals(String.valueOf(row.get("is_guest")));
        if("GUEST".equals(type) && !guestRow) return null;
        if("USER".equals(type) && guestRow) return null;
        if("ADMIN".equals(type) || "CS".equals(type)) {
            String role;
            try {
                role=com.delta.common.security.utils.AdminRolePolicy.normalize(String.valueOf(row.get("role")));
            } catch (com.delta.common.exception.BusinessException invalidRole) {
                return null;
            }
            if (!type.equals(com.delta.common.security.utils.AdminRolePolicy.effectiveRole(role))
                    || row.get("auth_version") == null) return null;
        }
        String ownerStamp="";
        if("PLAYER".equals(type) && row.get("openid")!=null) {
            var owners=jdbc.queryForList("SELECT status,deleted,password,auth_version FROM `user` WHERE openid=?",row.get("openid"));
            if(owners.size()>1) return null;
            if(owners.size()==1) {
                var owner=owners.get(0);
                if(!"1".equals(String.valueOf(owner.get("status"))) || !"0".equals(String.valueOf(owner.get("deleted")))) return null;
                ownerStamp=":"+owner.get("auth_version")+":"+owner.get("password");
            }
        }
        String input=type+":"+id+":"+row.get("status")+":"+row.get("role")+":"+row.get("password")+":"+row.get("phone")+":"+row.get("openid")+":"+row.get("auth_version")+ownerStamp + (staff(type) ? ":"+row.get("assigned_role")+":"+row.get("role_grants") : "");
        try {return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }

    private SecretKey getKey() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }
}
