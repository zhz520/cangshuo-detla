package com.delta.admin.observability;

import com.delta.common.chat.handler.ChatWebSocketHandler;
import com.delta.common.chat.service.ChatServiceImpl;
import com.delta.common.security.service.*;
import com.delta.common.tenant.*;
import com.delta.common.websocket.ChatHandshakeInterceptor;
import com.delta.common.websocket.manager.WebSocketSessionManager;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.server.*;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.*;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class WebSocketLogContextTest {
    @AfterEach void clear() { MDC.clear(); TenantContext.clear(); }

    @Test
    void handshakeTraceSurvivesCallbacksButRoleRequiresSuccessfulFrameAuthentication() throws Exception {
        var p = RequestLogContextTest.tenants();
        var registry = new TenantRegistry(p);
        var limits = mock(RateLimitService.class);
        var tokens = mock(TokenService.class);
        var handler = new ChatWebSocketHandler(new WebSocketSessionManager(), mock(ChatServiceImpl.class), tokens, limits);
        ReflectionTestUtils.setField(handler, "tenantProperties", p);
        var handshake = new ChatHandshakeInterceptor(limits, registry, p);
        var http = new TenantRequestFilter(registry, new ObjectMapper());
        Map<String, Object> attrs = new HashMap<>();
        var request = RequestLogContextTest.request("alpha.invalid");
        request.addHeader("Origin", "https://alpha.invalid");
        var response = new MockHttpServletResponse();
        http.doFilter(request, response, (r, s) -> assertThat(handshake.beforeHandshake(
                new ServletServerHttpRequest(request), new ServletServerHttpResponse(response), handler, attrs)).isTrue());
        String trace = response.getHeader("X-Trace-Id");
        assertThat(trace).matches("[0-9a-f]{32}");

        var session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("test-socket");
        when(session.getAttributes()).thenReturn(attrs);
        var previous = Map.of("tenantId", "beta", "traceId", "outer", "role", "ADMIN");
        MDC.setContextMap(previous);
        var verified = Map.<String, Object>of("userId", 7L, "userType", "GUEST");
        var checks = new java.util.concurrent.atomic.AtomicInteger();
        when(tokens.authenticate("fixture-session")).thenAnswer(call -> {
            assertContext(trace, "ANONYMOUS"); // never label a revalidation as already authorized
            return checks.incrementAndGet() <= 2 ? verified : null;
        });
        doAnswer(call -> {
            assertContext(trace, "GUEST"); // actual principal, not the normalized USER chat persona
            return null;
        }).when(session).sendMessage(any(TextMessage.class));
        doAnswer(call -> { assertContext(trace, "ANONYMOUS"); return null; }).when(session).close();

        handler.afterConnectionEstablished(session);
        handler.handleMessage(session, new TextMessage("""
                {"type":"auth","token":"fixture-session","chatRole":"USER","role":"ADMIN","tenantId":"beta","traceId":"forged"}
                """));
        handler.handleMessage(session, new TextMessage("""
                {"type":"ping","role":"ADMIN","tenantId":"beta","traceId":"forged"}
                """));
        handler.handleMessage(session, new TextMessage("{\"type\":\"ping\"}")); // now revoked
        verify(session, times(2)).sendMessage(any(TextMessage.class));
        verify(session).close();
        handler.afterConnectionClosed(session, CloseStatus.NORMAL);
        assertThat(MDC.getCopyOfContextMap()).isEqualTo(previous);
        assertThat(TenantContext.currentIdOrNull()).isNull();
    }

    @Test
    void standaloneHandshakeCannotKeepAnUnverifiedTenantAttribute() {
        var p = new TenantProperties();
        var handshake = new ChatHandshakeInterceptor(mock(RateLimitService.class), new TenantRegistry(p), p);
        Map<String, Object> attrs = new HashMap<>();
        attrs.put("tenantId", "beta");
        assertThat(handshake.beforeHandshake(new ServletServerHttpRequest(RequestLogContextTest.request("alpha.invalid")),
                new ServletServerHttpResponse(new MockHttpServletResponse()), mock(WebSocketHandler.class), attrs)).isTrue();
        assertThat(attrs).doesNotContainKey("tenantId");
    }

    @Test
    void malformedFrameClosesWithinTheSessionScopeAndRestoresTheContainerThread() throws Exception {
        var tokens = mock(TokenService.class);
        var handler = new ChatWebSocketHandler(new WebSocketSessionManager(), mock(ChatServiceImpl.class),
                tokens, mock(RateLimitService.class));
        var context = com.delta.common.observability.LogContext.request();
        var session = mock(WebSocketSession.class);
        when(session.getAttributes()).thenReturn(Map.of("tenantId", "alpha", ChatHandshakeInterceptor.LOG_CONTEXT, context));
        when(session.isOpen()).thenReturn(true);
        doAnswer(call -> { assertContext(context.traceId(), "ANONYMOUS"); return null; })
                .when(session).close(CloseStatus.SERVER_ERROR);
        MDC.put("outer", "keep");
        handler.handleMessage(session, new TextMessage("{ invalid fixture"));
        verify(session).close(CloseStatus.SERVER_ERROR);
        verifyNoInteractions(tokens);
        assertThat(MDC.getCopyOfContextMap()).isEqualTo(Map.of("outer", "keep"));
        assertThat(TenantContext.currentIdOrNull()).isNull();
    }

    private void assertContext(String trace, String role) {
        assertThat(TenantContext.requireId()).isEqualTo("alpha");
        assertThat(MDC.getCopyOfContextMap()).isEqualTo(Map.of("traceId", trace, "tenantId", "alpha", "role", role));
    }
}
