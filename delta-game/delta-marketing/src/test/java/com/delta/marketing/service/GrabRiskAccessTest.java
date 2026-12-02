package com.delta.marketing.service;

import com.delta.common.exception.BusinessException;
import com.delta.common.security.service.StaffPermissions;
import com.delta.marketing.controller.GrabRiskController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class GrabRiskAccessTest {
    private final StaffPermissions permissions = mock(StaffPermissions.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final GrabRiskAccess access = new GrabRiskAccess(permissions);
    private final GrabRiskController controller = new GrabRiskController(new GrabRiskService(jdbc,access));

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private void login(String role, String... grants) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Map.of("userType",role,"userId",135040L),null,List.of()));
        when(permissions.forStaff(135040L,role)).thenReturn(List.of(grants));
    }

    private void denied(Runnable action, int code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(code));
        verifyNoInteractions(jdbc);
    }

    @Test void demoWildcardCannotReachAnyMutationEvenViaDirectServiceCall() {
        login("ADMIN","demo.read","*","system.manage");
        assertThat(access.require(false)).isEqualTo(135040L);
        denied(() -> controller.reviewGrabRiskEvent(1,null),403);
        denied(() -> controller.createGrabRiskWhitelist(null),403);
        denied(() -> controller.updateGrabRiskWhitelist(1,null),403);
        denied(() -> controller.revokeGrabRiskWhitelist(1),403);
    }

    @Test void staffAndClientRolesCannotReadOrWriteEvenWithWildcard() {
        for (String role : List.of("CS","PLAYER","USER","DEMO")) {
            login(role,"*");
            denied(controller::getGrabRiskOverview,403);
            denied(() -> controller.revokeGrabRiskWhitelist(1),403);
        }
    }

    @Test void browserDatetimeLocalPayloadBindsWithTheApplicationMapper() throws Exception {
        var builder = org.springframework.http.converter.json.Jackson2ObjectMapperBuilder.json();
        new com.delta.common.config.JacksonConfig().jsonCustomizer().customize(builder);
        var json = (com.fasterxml.jackson.databind.ObjectMapper)builder.build();
        String data = "{\"expiresAt\":\"2030-01-02T12:10:00\",\"reason\":\"fixture\"";
        var create = json.readValue(data+",\"playerId\":\"135040101\"}",com.delta.marketing.dto.GrabRiskDto.GrabRiskCreate.class);
        var edit = json.readValue(data+"}",com.delta.marketing.dto.GrabRiskDto.GrabRiskEdit.class);
        assertThat(edit.expiresAt()).isEqualTo(java.time.LocalDateTime.of(2030,1,2,12,10));
        assertThat(create.expiresAt()).isEqualTo(edit.expiresAt());
        assertThat(create.playerId()).isEqualTo(135040101L);
    }

    @Test void unknownReasonIsRejectedBeforeQuery() throws Exception {
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new com.delta.common.exception.GlobalExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/admin/grab-risk/events")
                .param("reason","NOT_A_GUARD_REASON"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value(400));
        verifyNoInteractions(jdbc,permissions);
    }

    @Test void adminMustHaveGrantAndAuthentication() {
        denied(controller::getGrabRiskOverview,401);
        login("ADMIN","order.read");
        denied(controller::getGrabRiskOverview,403);
        denied(() -> controller.createGrabRiskWhitelist(null),403);
        login("ADMIN","system.manage");
        assertThat(access.require(true)).isEqualTo(135040L);
    }
}
