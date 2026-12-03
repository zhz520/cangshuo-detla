package com.delta.admin.runtime;

import com.alibaba.druid.pool.DruidDataSource;
import com.delta.admin.controller.AdminRuntimeMetricsController;
import com.delta.admin.controller.AdminResourceStatsController;
import com.delta.common.config.SecurityConfig;
import com.delta.common.exception.GlobalExceptionHandler;
import com.delta.common.redis.service.RedisService;
import com.delta.common.security.filter.JwtAuthenticationFilter;
import com.delta.common.security.handler.AccessDeniedHandlerImpl;
import com.delta.common.security.handler.AuthenticationEntryPointImpl;
import com.delta.common.security.service.StaffPermissions;
import com.delta.common.security.service.TokenService;
import com.delta.common.tenant.*;
import com.delta.notification.service.NotificationDeliveryJobs;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import javax.sql.DataSource;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitWebConfig(RuntimeMetricsAccessTest.Config.class)
class RuntimeMetricsAccessTest {
    @Configuration
    @EnableWebMvc
    @Import({SecurityConfig.class, JwtAuthenticationFilter.class, TenantRequestFilter.class, TokenService.class,
            TenantRegistry.class, AuthenticationEntryPointImpl.class, AccessDeniedHandlerImpl.class,
            GlobalExceptionHandler.class, StaffPermissions.class, AdminRuntimeMetricsController.class,
            RuntimeOperatorMetrics.class, AdminResourceStatsController.class})
    static class Config {
        @Bean ObjectMapper json() { return new ObjectMapper().findAndRegisterModules(); }
        @Bean TenantProperties tenantProperties() {
            var properties = new TenantProperties();
            properties.setEnabled(true);
            for (String name : List.of("alpha", "bravo")) {
                var definition = new TenantProperties.Tenant();
                definition.setHosts(List.of(name + ".invalid"));
                properties.getTenants().put(name, definition);
            }
            return properties;
        }
        @Bean(destroyMethod = "close") TenantRoutingDataSource source() {
            return new TenantRoutingDataSource(Map.of("alpha", database(3, 1), "bravo", database(6, 4)));
        }
        @Bean JdbcTemplate jdbc(DataSource source) { return new JdbcTemplate(source); }

        private DruidDataSource database(int capacity, int pending) {
            var pool = new DruidDataSource();
            pool.setUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE");
            pool.setMaxActive(capacity);
            pool.setTestWhileIdle(false);
            var jdbc = new JdbcTemplate(pool);
            jdbc.execute("CREATE TABLE admin(id BIGINT PRIMARY KEY, deleted INT DEFAULT 0, role VARCHAR, status INT DEFAULT 1, password VARCHAR, phone VARCHAR, auth_version BIGINT NOT NULL DEFAULT 0, lock_time TIMESTAMP)");
            jdbc.update("INSERT INTO admin(id,role) VALUES (1,'ADMIN'),(2,'CS'),(3,'ADMIN')");
            jdbc.execute("CREATE TABLE staff_role(code VARCHAR, enabled INT, permissions VARCHAR)");
            jdbc.update("INSERT INTO staff_role VALUES ('ADMIN',1,'[\"system.manage\"]'),('CS',1,'[\"*\"]'),('limited',1,'[]')");
            jdbc.execute("CREATE TABLE staff_role_member(admin_id BIGINT, role_code VARCHAR)");
            jdbc.update("INSERT INTO staff_role_member VALUES (3,'limited')");
            for (var channel : NotificationDeliveryJobs.Channel.values()) {
                jdbc.execute("CREATE TABLE " + channel.table() + "(status VARCHAR, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
            }
            for (int i = 0; i < pending; i++) jdbc.update("INSERT INTO sms_notice_queue(status) VALUES ('PENDING')");
            jdbc.update("INSERT INTO sms_notice_queue(status) VALUES ('private-fixture-label')");
            return pool;
        }
    }

    @DynamicPropertySource static void properties(DynamicPropertyRegistry props) {
        // Ephemeral, local signing material. No fixture credential in the repository or logs.
        String localKey = UUID.randomUUID().toString() + UUID.randomUUID();
        props.add("jwt.secret", () -> localKey);
    }

    @Autowired WebApplicationContext app;
    @Autowired TokenService tokens;
    @Autowired TenantRequestFilter tenantFilter;
    @MockitoBean RedisService redis;
    @MockitoBean NotificationDeliveryJobs jobs;
    @MockitoBean TenantResourceStats resources;
    MockMvc mvc;

    @Test void resourceStatisticsRequiresAdminAndTheAuthenticatedTenantScope() throws Exception {
        when(resources.current()).thenAnswer(invocation -> new TenantResourceStats.Summary(
                TenantContext.requireId().equals("alpha") ? 2 : 7, 1, 100, 0, 0, 0, 0));
        mvc.perform(resourceRequest("alpha")).andExpect(status().isUnauthorized());
        mvc.perform(resourceRequest("alpha").header("Authorization", bearer("alpha", 2, "CS")))
                .andExpect(status().isForbidden());
        mvc.perform(resourceRequest("bravo").header("Authorization", bearer("alpha", 1, "ADMIN")))
                .andExpect(status().isUnauthorized());
        verify(resources, never()).current();
        mvc.perform(resourceRequest("alpha").param("tenantId", "bravo").header("X-Tenant-Id", "bravo")
                        .header("Authorization", bearer("alpha", 1, "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.enabledModuleCount").value(2));
        mvc.perform(resourceRequest("bravo").header("Authorization", bearer("bravo", 1, "ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.enabledModuleCount").value(7));
    }

    private MockHttpServletRequestBuilder resourceRequest(String tenant) {
        return get("/admin/system/resource-stats").with(request -> {
            request.setServerName(tenant + ".invalid");
            return request;
        });
    }

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(app).addFilters(tenantFilter).apply(springSecurity()).build();
        var sessions = new HashMap<String, Object>();
        doAnswer(call -> {
            sessions.put(TenantContext.requireId() + ":" + call.getArgument(0), call.getArgument(1));
            return null;
        }).when(redis).set(anyString(), any(), anyLong(), any());
        when(redis.get(anyString())).thenAnswer(call -> sessions.get(TenantContext.requireId() + ":" + call.getArgument(0)));
        when(jobs.currentPoll(any())).thenReturn(new NotificationDeliveryJobs.Poll(NotificationDeliveryJobs.Outcome.NOT_RUN, null));
    }

    @Test void signedAdministratorGetsOnlyOwnAggregatesEvenWithAnotherTenantInTheQuery() throws Exception {
        var request = request("alpha").param("tenantId", "bravo").header("X-Tenant-Id", "bravo")
                .header("Authorization", bearer("alpha", 1, "ADMIN"));
        String body = mvc.perform(request).andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.queues.sms_notice_queue.counts.byStatus.PENDING").value(1))
                .andExpect(jsonPath("$.data.queues.sms_notice_queue.counts.other").value(1))
                .andExpect(jsonPath("$.data.pool.maximum").value(3)).andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("private-fixture-label", "userId", "recipient", "phone", "openid", "message",
                "jdbc:", "alpha.invalid", "password", "Bearer ");
        mvc.perform(request("bravo").header("Authorization", bearer("bravo", 1, "ADMIN")))
                .andExpect(jsonPath("$.data.queues.sms_notice_queue.counts.byStatus.PENDING").value(4))
                .andExpect(jsonPath("$.data.pool.maximum").value(6));
    }

    @Test void anonymousWrongHostAndCrossTenantClaimNeverReachInspection() throws Exception {
        mvc.perform(request("alpha")).andExpect(status().isUnauthorized());
        String authorization = bearer("alpha", 1, "ADMIN");
        mvc.perform(request("unknown").header("Authorization", authorization)).andExpect(status().isNotFound());
        mvc.perform(request("bravo").header("Authorization", authorization)).andExpect(status().isUnauthorized());
        verify(jobs, never()).currentPoll(any());
        assertThat(TenantContext.currentIdOrNull()).isNull();
    }

    @Test void poolReportsOnlyConnectionsHeldInTheAuthenticatedTenant() throws Exception {
        try (var held = TenantContext.callAs("bravo", () -> app.getBean(DataSource.class).getConnection())) {
            mvc.perform(request("alpha").header("Authorization", bearer("alpha", 1, "ADMIN")))
                    .andExpect(jsonPath("$.data.pool.active").value(0));
            mvc.perform(request("bravo").header("Authorization", bearer("bravo", 1, "ADMIN")))
                    .andExpect(jsonPath("$.data.pool.active").value(1));
        }
    }

    @Test void bothAdminRoleAndDatabasePermissionAreRequired() throws Exception {
        mvc.perform(request("alpha").header("Authorization", bearer("alpha", 2, "CS")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.data").doesNotExist());
        mvc.perform(request("alpha").header("Authorization", bearer("alpha", 3, "ADMIN")))
                .andExpect(jsonPath("$.code").value(403)).andExpect(jsonPath("$.data").doesNotExist());
        verify(jobs, never()).currentPoll(any());
    }

    private String bearer(String scope, long id, String role) throws Exception {
        return "Bearer " + TenantContext.callAs(scope, () -> tokens.createToken(id, role));
    }

    private MockHttpServletRequestBuilder request(String host) {
        return get("/admin/operations/runtime").with(req -> { req.setServerName(host + ".invalid"); return req; });
    }
}
