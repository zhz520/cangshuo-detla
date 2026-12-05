package com.delta.admin;

import com.delta.identity.controller.SmsGatewayAdminController;
import com.delta.common.sms.service.SmsGatewayClient;
import com.delta.common.sms.service.SmsRecordsQuery;
import com.delta.common.config.SecurityConfig;
import com.delta.common.exception.GlobalExceptionHandler;
import com.delta.common.security.filter.JwtAuthenticationFilter;
import com.delta.common.security.handler.AccessDeniedHandlerImpl;
import com.delta.common.security.handler.AuthenticationEntryPointImpl;
import com.delta.common.security.service.StaffPermissions;
import com.delta.common.security.service.TokenService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest(classes = SmsRecordsPermissionsTest.Config.class)
@AutoConfigureMockMvc
class SmsRecordsPermissionsTest {
    @Configuration
    @EnableAutoConfiguration(excludeName = "com.alibaba.druid.spring.boot3.autoconfigure.DruidDataSourceAutoConfigure")
    @Import({SecurityConfig.class, JwtAuthenticationFilter.class, AuthenticationEntryPointImpl.class,
            AccessDeniedHandlerImpl.class, GlobalExceptionHandler.class, SmsGatewayAdminController.class, com.delta.notification.controller.SmsNoticeAdminController.class})
    static class Config {}

    @Autowired MockMvc mvc;
    @MockBean TokenService tokens;
    @MockBean com.delta.notification.service.SmsNoticeService notices;
    @MockBean com.delta.identity.service.AuthorityServiceSettings settings;
    @MockBean SmsGatewayClient gateway;
    @MockBean SmsRecordsQuery client;
    @MockBean(name = "staffPermissions") StaffPermissions permissions;

    @Test
    void recordsRequireBothAdminRoleAndSystemManage() throws Exception {
        when(permissions.canAccessSmsRecords()).thenCallRealMethod();
        for (List<String> grants : List.of(List.of("demo.read","*","system.manage"), List.of("demo.read","system.manage"), List.of("order.read"))) {
            when(permissions.forStaff(1L, "ADMIN")).thenReturn(grants);
            for (String path : List.of("/admin/sms/records","/admin/sms/notifications")) {
                mvc.perform(get(path).with(role("ADMIN", 1))).andExpect(jsonPath("$.code").value(403));
                mvc.perform(get(path).with(role("CS", 2))).andExpect(jsonPath("$.code").value(403));
            }
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/admin/sms/notifications/id/retry")
                    .with(role("ADMIN", 1))).andExpect(jsonPath("$.code").value(403));
        }
        org.mockito.Mockito.verifyNoInteractions(client, notices);
        when(permissions.forStaff(1L, "ADMIN")).thenReturn(List.of("*"));
        mvc.perform(get("/admin/sms/notifications").with(role("ADMIN", 1))).andExpect(jsonPath("$.code").value(200));
        verify(notices).smsQueue();
        when(permissions.forStaff(1L, "ADMIN")).thenReturn(List.of("system.manage"));
        mvc.perform(get("/admin/sms/records").param("instanceId", "other").with(role("ADMIN", 1)))
                .andExpect(jsonPath("$.code").value(400));
        org.mockito.Mockito.verifyNoInteractions(client);
        when(client.records(20)).thenReturn(new SmsRecordsQuery.SmsRecords(List.of()));
        mvc.perform(get("/admin/sms/records").with(role("ADMIN", 1)))
                .andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.data.records").isArray());
        verify(client).records(20);
    }

    private RequestPostProcessor role(String type, long id) {
        return authentication(new UsernamePasswordAuthenticationToken(Map.of("userId", id, "userType", type),
                null, List.of(new SimpleGrantedAuthority("ROLE_" + type))));
    }

}
