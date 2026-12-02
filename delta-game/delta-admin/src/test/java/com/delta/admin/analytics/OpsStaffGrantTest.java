package com.delta.admin.analytics;

import com.delta.admin.config.StaffPermissionConfig;
import com.delta.common.security.service.StaffPermissions;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

import static org.mockito.Mockito.*;

class OpsStaffGrantTest {
    private static class Registry extends InterceptorRegistry {
        HandlerInterceptor only() { return (HandlerInterceptor)getInterceptors().get(0); }
    }
    @AfterEach void reset() { SecurityContextHolder.clearContext(); }
    @Test void topicsUseFinancialReadWhileObservationMaintenanceRequiresSystemRights() throws Exception {
        var grants = mock(StaffPermissions.class);
        var registry = new Registry();
        new StaffPermissionConfig(grants).addInterceptors(registry);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Map.of("userId", 42L, "userType", "ADMIN"), null, List.of()));
        var response = new MockHttpServletResponse();
        for (String topic : List.of("customers","coupons","refunds")) {
            registry.only().preHandle(new MockHttpServletRequest("GET","/api/admin/ops-analytics/"+topic),response,new Object());
        }
        registry.only().preHandle(new MockHttpServletRequest("PUT","/api/admin/grab-risk/whitelist/5"),response,new Object());
        verify(grants,times(3)).require("finance.read");
        verify(grants).require("system.manage");
        verifyNoMoreInteractions(grants);
    }
}
