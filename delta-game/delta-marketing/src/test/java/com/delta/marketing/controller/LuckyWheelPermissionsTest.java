package com.delta.marketing.controller;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.delta.common.exception.BusinessException;
import com.delta.common.security.service.StaffPermissions;
import com.delta.marketing.wheel.LuckyWheelService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class LuckyWheelPermissionsTest {
    @EnableMethodSecurity
    static class Security {}

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void adminNeedsGrantAndDemoCannotWriteAndUserCannotUseAdminEndpoints() {
        var wheel = mock(LuckyWheelService.class);
        var permissions = mock(StaffPermissions.class);
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(Security.class, LuckyWheelController.class, LuckyWheelAdminController.class);
            context.registerBean(LuckyWheelService.class, () -> wheel);
            context.registerBean("staffPermissions", StaffPermissions.class, () -> permissions);
            context.refresh();
            var admin = context.getBean(LuckyWheelAdminController.class);
            var customer = context.getBean(LuckyWheelController.class);

            login("CS");
            assertThatThrownBy(() -> admin.activities(null, 20)).isInstanceOf(AccessDeniedException.class);
            login("GUEST");
            assertThatThrownBy(() -> customer.draw(20)).isInstanceOf(AccessDeniedException.class);
            login("USER");
            assertThatThrownBy(() -> admin.records(null, null, 20)).isInstanceOf(AccessDeniedException.class);
            customer.draw(20);
            verify(wheel).draw(20, 7);
            login("ADMIN");
            assertThatThrownBy(() -> admin.fulfill(30)).isInstanceOf(AccessDeniedException.class);
            when(permissions.allowed("system.manage")).thenReturn(true);
            when(permissions.forStaff(7L, "ADMIN")).thenReturn(List.of("demo.read", "*"));
            assertThatThrownBy(() -> admin.fulfill(30)).isInstanceOfSatisfying(BusinessException.class,
                    ex -> assertThat(ex.getCode()).isEqualTo(403));
            verify(wheel, never()).fulfill(anyLong(), anyLong());
            when(permissions.forStaff(7L, "ADMIN")).thenReturn(List.of("system.manage"));
            admin.fulfill(30);
            verify(wheel).fulfill(30, 7);
        }
    }

    private static void login(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Map.of("userId", 7L, "userType", role), null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }
}
