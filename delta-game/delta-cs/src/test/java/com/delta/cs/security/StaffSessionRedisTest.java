package com.delta.cs.security;

import com.delta.common.config.RedisConfig;
import com.delta.common.constant.CacheConstants;
import com.delta.common.exception.BusinessException;
import com.delta.common.redis.service.RedisService;
import com.delta.common.security.service.StaffSessionRotation;
import com.delta.common.security.service.TokenService;
import com.delta.common.tenant.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Only the disposable, marked loopback fixture. No keyspace enumeration or shared-database cleanup. */
@EnabledIfEnvironmentVariable(named = "P2B_LEASE_PORT", matches = "[1-9][0-9]*")
class StaffSessionRedisTest {
    static LettuceConnectionFactory connection;
    final String tenant = "staff-qa-" + UUID.randomUUID();
    final TokenService tokens = new TokenService();
    final Set<String> myKeys = new HashSet<>();
    final Map<String,Object> account = new ConcurrentHashMap<>();
    RedisTemplate<String,Object> template;
    RedisService redis;
    StaffSessionRotation rotations;
    TenantContext.Scope scope;

    @BeforeAll static void connect() {
        connection = new LettuceConnectionFactory("127.0.0.1", Integer.parseInt(System.getenv("P2B_LEASE_PORT")));
        connection.afterPropertiesSet();
        if (!"private-lease-fixture".equals(new StringRedisTemplate(connection).opsForValue().get("p2b:test:fixture")))
            throw new IllegalStateException("需要隔离 Redis 测试实例");
    }
    @AfterAll static void disconnect() { if (connection != null) connection.destroy(); }

    @BeforeEach void setup() throws Exception {
        var props = new TenantProperties();
        props.setEnabled(true);
        var fixture = new TenantProperties.Tenant();
        fixture.setHosts(List.of("fixture.invalid"));
        props.getTenants().put(tenant, fixture);
        var encoder = new TenantKeyEncoder(new TenantRegistry(props));
        scope = TenantContext.open(tenant);
        template = new RedisConfig().redisTemplate(connection);
        redis = new RedisService(template, encoder);
        rotations = new StaffSessionRotation(template, encoder);
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(i -> List.of(Map.copyOf(account)));
        account.put("status", 1); account.put("role", "CS"); account.put("auth_version", 0L);
        var bytes = new byte[48]; new java.security.SecureRandom().nextBytes(bytes);
        field("secret", Base64.getEncoder().encodeToString(bytes));
        field("redisService", redis); field("tenantProperties", props); field("jdbc", jdbc);
        field("expiration", 60_000L);
    }
    void field(String name, Object value) throws Exception {
        var f = TokenService.class.getDeclaredField(name); f.setAccessible(true); f.set(tokens, value);
    }
    String issue(String role) {
        String value = tokens.createToken(9L, role);
        var ref = tokens.parseToken(value).get("uuid",String.class).split("\\.")[0];
        String key = CacheConstants.LOGIN_TOKEN_KEY + ref;
        for (String suffix : List.of("", ":current", ":previous")) myKeys.add("delta:" + tenant + ":" + key + suffix);
        return value;
    }
    String key(String value) {
        return CacheConstants.LOGIN_TOKEN_KEY + tokens.parseToken(value).get("uuid",String.class).split("\\.")[0];
    }
    String renew(String value) { return tokens.refreshStaff(value, rotations); }
    boolean valid(String value) { return tokens.authenticate(value) != null; }
    void denied(String value) {
        assertFalse(valid(value));
        assertEquals(401, assertThrows(BusinessException.class, () -> renew(value)).getCode());
    }
    @AfterEach void cleanup() {
        try { if (!myKeys.isEmpty()) template.delete(myKeys); }
        finally { if (scope != null) scope.close(); }
    }

    @Test void idleAndAbsoluteDeadlinesBoundBothRedisAndSignedCredentials() throws Exception {
        String value = issue("CS");
        assertTrue(valid(value));
        String key = key(value);
        long ttl = template.getExpire("delta:"+tenant+":"+key+":current");
        assertTrue(ttl > 604790 && ttl <= 604800);
        long absolute = template.getExpire("delta:"+tenant+":"+key);
        assertTrue(absolute > 1209590 && absolute <= 1209600);
        // Force expiration of just this test family's lease; stale signed material cannot revive it.
        redis.expire(key + ":current", 1, TimeUnit.MILLISECONDS);
        Thread.sleep(30);
        denied(value);
        field("staffMaxSeconds", 4L);
        field("staffIdleSeconds", 3L);
        String bounded = issue("CS");
        long hard = ((Number) tokens.authenticate(bounded).get("staffDeadline")).longValue();
        Thread.sleep(1200);
        String finalWindow = renew(bounded);
        assertFalse(bounded.equals(finalWindow));
        assertTrue(tokens.parseToken(finalWindow).getExpiration().getTime() <= hard);
        assertTrue(Objects.equals(finalWindow, renew(finalWindow)));
        Thread.sleep(Math.max(0, hard - System.currentTimeMillis()) + 100);
        denied(finalWindow); denied(bounded);
    }

    @Test void parallelRotationsReturnOneSuccessorAndLogoutKillsEveryGeneration() throws Exception {
        field("staffIdleSeconds", 8L); field("staffMaxSeconds", 40L);
        String initial = issue("CS");
        Thread.sleep(2150);
        var pool = Executors.newFixedThreadPool(8);
        try {
            var start = new CountDownLatch(1);
            var futures = new ArrayList<Future<String>>();
            for (int i=0; i<8; i++) futures.add(pool.submit(() -> TenantContext.callAs(tenant, () -> {
                start.await(); return renew(initial);
            })));
            start.countDown();
            Set<String> winners = new HashSet<>();
            for (var future : futures) winners.add(future.get(6,TimeUnit.SECONDS));
            assertEquals(1, winners.size());
            String next = winners.iterator().next();
            assertTrue(!initial.equals(next) && valid(next));
            assertTrue(tokens.parseToken(next).getExpiration().after(tokens.parseToken(initial).getExpiration()));
            assertTrue(Objects.equals(renew(initial), next));
            redis.delete(key(initial) + ":previous"); // end the bounded in-flight grace
            denied(initial);
            var concurrent = pool.submit(() -> TenantContext.callAs(tenant, () -> {
                try { return renew(next); } catch (BusinessException e) { return null; }
            }));
            tokens.revoke(next);
            String racing = concurrent.get(6, TimeUnit.SECONDS);
            if (racing != null) denied(racing);
            denied(next); denied(initial);
        } finally { pool.shutdownNow(); }
    }

    @Test void accountStatusRolePasswordAndEpochChangesInvalidateAllAffectedDevices() {
        for (String property : List.of("status","role","password","auth_version","assigned_role","role_grants")) {
            account.put("role","ADMIN"); account.put("status",1);
            String first = issue("ADMIN"), second = issue("ADMIN");
            assertTrue(valid(first) && valid(second));
            account.put(property, switch(property) {
                case "status" -> 0; case "role" -> "CS"; case "auth_version" -> 1L;
                default -> UUID.randomUUID().toString();
            });
            denied(first); denied(second);
        }
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @org.springframework.web.servlet.config.annotation.EnableWebMvc
    @org.springframework.context.annotation.Import({
            com.delta.common.config.SecurityConfig.class,
            com.delta.common.security.filter.JwtAuthenticationFilter.class,
            com.delta.common.security.handler.AuthenticationEntryPointImpl.class,
            com.delta.common.security.handler.AccessDeniedHandlerImpl.class,
            com.delta.cs.controller.CsAuthController.class, com.delta.system.controller.AdminController.class
    })
    static class HttpSecurityFixture {}

    @Test void realHttpSecurityChainProtectsRefreshAndAdministrativeRevocation() throws Exception {
        var ctx = new org.springframework.web.context.support.AnnotationConfigWebApplicationContext();
        ctx.setServletContext(new org.springframework.mock.web.MockServletContext());
        var admins = mock(com.delta.system.service.AdminService.class);
        doAnswer(i -> { account.put("auth_version", 1L); return null; }).when(admins).forceOffline(9L);
        var grants = mock(com.delta.common.security.service.StaffPermissions.class);
        ctx.addBeanFactoryPostProcessor(factory -> {
            factory.registerSingleton("sessions",tokens);
            factory.registerSingleton("rotation",rotations);
            factory.registerSingleton("staffPermissions",grants);
            factory.registerSingleton("admins",admins);
            factory.registerSingleton("login",mock(com.delta.cs.service.AdminAuthService.class));
            factory.registerSingleton("verification",mock(com.delta.common.security.service.VerificationService.class));
        });
        ctx.register(HttpSecurityFixture.class);
        try {
            ctx.refresh();
            var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(ctx)
                    .addFilters(ctx.getBean("springSecurityFilterChain",jakarta.servlet.Filter.class)).build();
            String refresh="/cs/auth/refresh", kick="/system/admin/9/force-offline";
            assertEquals(401, http(mvc,refresh,null));
            String user = issue("USER");
            assertEquals(403, http(mvc,refresh,user));
            String cs = issue("CS");
            assertEquals(200, http(mvc,refresh,cs));
            when(grants.allowed("system.manage")).thenReturn(true);
            assertEquals(403, http(mvc,kick,cs));
            account.put("role","ADMIN");
            String first = issue("ADMIN"), second = issue("ADMIN");
            when(grants.allowed("system.manage")).thenReturn(false);
            assertEquals(403, http(mvc,kick,first)); assertTrue(valid(second));
            when(grants.allowed("system.manage")).thenReturn(true);
            assertEquals(200, http(mvc,kick,first));
            verify(admins,times(1)).forceOffline(9L);
            assertEquals(401, http(mvc,refresh,second));
            assertEquals(401, http(mvc,kick,first));
        } finally { ctx.close(); }
    }
    static int http(org.springframework.test.web.servlet.MockMvc mvc,String path,String credential) throws Exception {
        var req=org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path);
        if (credential != null) req.header("Authorization","Bearer "+credential);
        return mvc.perform(req).andReturn().getResponse().getStatus();
    }

    @Test void staffOnlyRefreshAndStrictTenantBinding() throws Exception {
        String cs = issue("CS");
        assertEquals(401, assertThrows(BusinessException.class, () -> tokens.createToken(9L, "ADMIN")).getCode());
        String user = issue("USER");
        assertTrue(valid(user));
        assertEquals(401, assertThrows(BusinessException.class, () -> renew(user)).getCode());
        scope.close(); scope = null;
        denied(cs);
        TenantContext.runAs("other-fixture", () -> { denied(cs); tokens.revoke(cs); });
        scope = TenantContext.open(tenant); assertTrue(valid(cs));
    }
}
