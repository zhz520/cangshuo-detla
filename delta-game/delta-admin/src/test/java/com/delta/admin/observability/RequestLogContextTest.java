package com.delta.admin.observability;

import com.delta.common.security.filter.JwtAuthenticationFilter;
import com.delta.common.security.service.TokenService;
import com.delta.common.tenant.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RequestLogContextTest {
    private static final String SPOOF = "a".repeat(32);

    @AfterEach
    void clear() {
        MDC.clear();
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    static TenantProperties tenants() {
        var properties = new TenantProperties();
        properties.setEnabled(true);
        for (String id : List.of("alpha", "beta")) {
            var tenant = new TenantProperties.Tenant();
            tenant.setHosts(List.of(id + ".invalid"));
            properties.getTenants().put(id, tenant);
        }
        return properties;
    }

    static MockHttpServletRequest request(String host) {
        var request = new MockHttpServletRequest("GET", "/probe");
        request.setServerName(host);
        request.addHeader("X-Trace-Id", SPOOF);
        request.addHeader("X-Tenant-Id", "beta");
        request.addHeader("X-Role", "ADMIN");
        request.setParameter("traceId", SPOOF);
        return request;
    }

    @Test
    void httpAndAsyncUseOnlyVerifiedIdentityAndRestoreBothThreadsAfterFailure() throws Exception {
        var properties = tenants();
        var http = new TenantRequestFilter(new TenantRegistry(properties), new ObjectMapper());
        var tokenService = mock(TokenService.class);
        var auth = new JwtAuthenticationFilter(tokenService);
        ReflectionTestUtils.setField(auth, "tenantProperties", properties);
        var request = request("alpha.invalid");
        var response = new MockHttpServletResponse();
        var claims = mock(Claims.class);
        when(tokenService.getToken(request)).thenReturn("fixture-session");
        when(tokenService.parseToken("fixture-session")).thenReturn(claims);
        when(claims.get("tenantId", String.class)).thenReturn("alpha");
        when(claims.get("uuid", String.class)).thenReturn("fixture-ref");
        when(claims.get("userId")).thenReturn(1L);
        when(claims.get("userType")).thenReturn("USER");
        when(tokenService.getUserContext("fixture-ref")).thenReturn(Map.of("tenantId", "alpha", "userType", "USER", "userId", 1L));

        Map<String, String> before = Map.of("outer", "caller", "traceId", SPOOF, "role", "ADMIN");
        MDC.setContextMap(before);
        var work = new java.util.concurrent.atomic.AtomicReference<Runnable>();
        http.doFilter(request, response, (req, res) -> auth.doFilter(req, res, (ignored, alsoIgnored) -> {
            String trace = response.getHeader("X-Trace-Id");
            assertThat(trace).matches("[0-9a-f]{32}").isNotEqualTo(SPOOF);
            var expected = Map.of("traceId", trace, "tenantId", "alpha", "role", "USER");
            assertThat(MDC.getCopyOfContextMap()).containsAllEntriesOf(expected);
            // Raw MDC is not the source of identity, even if its contents look valid.
            MDC.put("traceId", SPOOF);
            MDC.put("tenantId", "beta");
            MDC.put("role", "ADMIN");
            MDC.put("unrelated", "caller-only");
            work.set(new TenantTaskDecorator().decorate(() -> {
                assertThat(TenantContext.requireId()).isEqualTo("alpha");
                assertThat(MDC.getCopyOfContextMap()).isEqualTo(expected);
                throw new IllegalStateException("probe");
            }));
        }));
        assertThat(MDC.getCopyOfContextMap()).isEqualTo(before);
        assertThat(TenantContext.currentIdOrNull()).isNull();

        var worker = Executors.newSingleThreadExecutor();
        try {
            worker.submit(() -> {
                var previous = Map.of("outer", "worker", "tenantId", "beta", "role", "CS");
                MDC.setContextMap(previous);
                assertThatThrownBy(work.get()::run).isInstanceOf(IllegalStateException.class).hasMessage("probe");
                assertThat(MDC.getCopyOfContextMap()).isEqualTo(previous);
                assertThat(TenantContext.currentIdOrNull()).isNull();
            }).get(5, TimeUnit.SECONDS);
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    void rejectedAndAnonymousRequestsNeverReuseIncomingOrPreviousMetadata() throws Exception {
        var p = tenants();
        var http = new TenantRequestFilter(new TenantRegistry(p), new ObjectMapper());
        var rejected = new MockHttpServletResponse();
        http.doFilter(request("unknown.invalid"), rejected, (a, b) -> fail("unknown host accepted"));
        assertThat(rejected.getStatus()).isEqualTo(404);
        assertThat(rejected.getHeader("X-Trace-Id")).matches("[0-9a-f]{32}").isNotEqualTo(SPOOF);
        var legacy = new TenantRequestFilter(new TenantRegistry(new TenantProperties()), new ObjectMapper());
        var response = new MockHttpServletResponse();
        MDC.put("outer", "preserve");
        assertThatThrownBy(() -> legacy.doFilter(request("alpha.invalid"), response, (a, b) -> {
            assertThat(MDC.get("traceId")).isEqualTo(response.getHeader("X-Trace-Id"))
                    .isNotEqualTo(rejected.getHeader("X-Trace-Id"));
            assertThat(MDC.get("role")).isEqualTo("ANONYMOUS");
            assertThat(MDC.get("tenantId")).isEqualTo("-");
            throw new IOException("probe");
        })).isInstanceOf(IOException.class);
        assertThat(MDC.getCopyOfContextMap()).containsExactlyEntriesOf(Map.of("outer", "preserve"));
    }

    @Test
    void tokenFromAnotherTenantCannotLabelTheRequestOrItsContinuation() throws Exception {
        var p = tenants();
        var http = new TenantRequestFilter(new TenantRegistry(p), new ObjectMapper());
        var tokens = mock(TokenService.class);
        var auth = new JwtAuthenticationFilter(tokens);
        ReflectionTestUtils.setField(auth, "tenantProperties", p);
        var request = request("alpha.invalid");
        var claims = mock(Claims.class);
        when(tokens.getToken(request)).thenReturn("fixture-foreign");
        when(tokens.parseToken("fixture-foreign")).thenReturn(claims);
        when(claims.get("tenantId", String.class)).thenReturn("beta");
        http.doFilter(request, new MockHttpServletResponse(), (r, s) -> auth.doFilter(r, s, (a, b) -> {
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            var expected = MDC.getCopyOfContextMap();
            assertThat(expected).containsEntry("role", "ANONYMOUS").containsEntry("tenantId", "alpha");
            new TenantTaskDecorator().decorate(() -> assertThat(MDC.getCopyOfContextMap()).isEqualTo(expected)).run();
        }));
        verify(tokens, never()).getUserContext(any());
        assertThat(MDC.get("traceId")).isNull();
    }

    @Test
    void scheduledFailureDoesNotLeakAcrossTenantIterationsOrBackToCaller() {
        var before = Map.of("tenantId", "wrong", "traceId", SPOOF, "role", "ADMIN");
        MDC.setContextMap(before);
        var seen = new HashMap<String, String>();
        TenantScheduler.forEachScope(new TenantRegistry(tenants()), () -> {
            String tenant = TenantContext.requireId();
            assertThat(MDC.get("tenantId")).isEqualTo(tenant);
            assertThat(MDC.get("role")).isEqualTo("SYSTEM");
            String trace = MDC.get("traceId");
            assertThat(trace).matches("[0-9a-f]{32}").isNotEqualTo(SPOOF);
            seen.put(tenant, trace);
            throw new IOException("scheduled fixture");
        });
        assertThat(seen).containsOnlyKeys("alpha", "beta");
        assertThat(seen.values()).doesNotHaveDuplicates();
        assertThat(MDC.getCopyOfContextMap()).isEqualTo(before);
        assertThat(TenantContext.currentIdOrNull()).isNull();
    }
}
