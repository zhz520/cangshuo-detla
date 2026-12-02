package com.delta.reporting.ops;

import com.delta.common.exception.BusinessException;
import com.delta.common.security.service.StaffPermissions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OpsAnalyticsReportingSecurityTest {
    @Test void allReportQueriesShareOneBoundedReadSnapshot() throws Exception {
        var attributes = new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource();
        for (var method : OpsAnalyticsService.class.getDeclaredMethods()) {
            if (!java.lang.reflect.Modifier.isPublic(method.getModifiers())) continue;
            var tx = attributes.getTransactionAttribute(method,OpsAnalyticsService.class);
            assertThat(tx).isNotNull();
            assertThat(tx.isReadOnly()).isTrue();
            assertThat(tx.getTimeout()).isEqualTo(10);
            assertThat(tx.getIsolationLevel()).isEqualTo(java.sql.Connection.TRANSACTION_REPEATABLE_READ);
        }
    }

    @TestConfiguration
    @EnableMethodSecurity static class Policy {}
    AnnotationConfigApplicationContext context;
    OpsAnalyticsController secured;
    OpsAnalyticsService reports;
    StaffPermissions permissions;

    @BeforeEach void setup() {
        context=new AnnotationConfigApplicationContext();
        reports=mock(OpsAnalyticsService.class); permissions=mock(StaffPermissions.class);
        context.register(Policy.class);
        context.registerBean("staffPermissions",StaffPermissions.class,()->permissions);
        context.registerBean(OpsAnalyticsController.class,()->new OpsAnalyticsController(reports));
        context.refresh();
        secured=context.getBean(OpsAnalyticsController.class);
    }
    @AfterEach void close() {SecurityContextHolder.clearContext();context.close();}
    private void login(String role) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                Map.of("userId",17L,"userType",role),"","ROLE_"+role));
    }
    private void assertDenied() {
        assertThatThrownBy(()->secured.customers(null,null,1,20,"day")).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->secured.coupons(null,null,1,20,null)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->secured.refunds(null,null,1,20,"rate")).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(reports);
    }

    @Test void onlyAdminWithFinanceReadCanReachAllReports() {
        when(permissions.allowed("finance.read")).thenReturn(true);
        for (String role : new String[]{"CS","PLAYER","GUEST","USER","DEMO"}) {login(role);assertDenied();}
        login("ADMIN");when(permissions.allowed("finance.read")).thenReturn(false);assertDenied();
        when(permissions.allowed("finance.read")).thenReturn(true);
        assertThat(secured.customers(null,null,1,20,"day").getCode()).isEqualTo(200);
        assertThat(secured.coupons(null,null,1,20,null).getCode()).isEqualTo(200);
        assertThat(secured.refunds(null,null,1,20,"rate").getCode()).isEqualTo(200);
        verify(reports).customers(null,null,1,20,"day");
        verify(reports).coupons(null,null,1,20,null);
        verify(reports).refunds(null,null,1,20,"rate");
    }

    @Test void demoCannotPostToReportRoutesEvenWithAdminBaseRole() throws Exception {
        login("ADMIN");when(permissions.allowed("finance.read")).thenReturn(true);
        var mvc=MockMvcBuilders.standaloneSetup(secured).build();
        for(String route:new String[]{"customers","coupons","refunds"})
            mvc.perform(post("/admin/ops-analytics/"+route)).andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(reports);
    }

    @Test void rejectsInvalidIntervalsPaginationTemplateAndSortBeforeAnyQuery() {
        var svc=new OpsAnalyticsService(mock(JdbcTemplate.class));
        var end=LocalDate.of(2031,3,2);
        assertThatThrownBy(()->svc.customers(end.plusDays(1),end,1,20,"day")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->svc.customers(end.minusDays(366),end,1,20,"day")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->svc.customers(null,end,1,20,"hour")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->svc.coupons(null,end,1,20,0L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->svc.refunds(null,end,0,10,"rate")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->svc.refunds(null,end,1,101,"rate")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->svc.refunds(null,end,1,20,"whatever")).isInstanceOf(BusinessException.class);
        assertThat(OpsPeriod.of(null,end,1,20).start()).isEqualTo(end.minusDays(29));
    }
}
