package com.delta.common.tenant;

import com.delta.common.observability.LogContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;

/** Resolves the tenant from the host resolved by the servlet container before any auth work. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 40)
@RequiredArgsConstructor
public class TenantRequestFilter extends OncePerRequestFilter {
    private final TenantRegistry registry;
    private final ObjectMapper json;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        LogContext context = LogContext.request();
        response.setHeader("X-Trace-Id", context.traceId());
        try (var diagnostics = context.open()) {
            filterByTenant(request, response, chain, context);
        }
    }

    /** 共享模式只接受已登记且启用的域名租户，未知域名不回退到默认租户。 */
    private void filterByTenant(HttpServletRequest request, HttpServletResponse response,
                                FilterChain chain, LogContext context) throws ServletException, IOException {
        if (!registry.isSharedEnabled()) {
            chain.doFilter(request, response);
            return;
        }
        TenantDefinition tenant = registry.findByHost(request.getServerName()).orElse(null);
        if (tenant == null) {
            reject(response, 404, "当前访问域名未登记");
            return;
        }
        if (!tenant.active()) {
            reject(response, 503, "当前租户暂不可用，请联系维护人员");
            return;
        }
        try (var tenantScope = TenantContext.open(tenant.id()); var diagnostics = context.open()) {
            chain.doFilter(request, response);
        }
    }

    private void reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("application/json");
        json.writeValue(response.getWriter(), Map.of("code", status, "msg", message));
    }
}
