package com.delta.admin;

import com.delta.common.customer.CsRoutingService;
import com.delta.common.security.service.StaffPermissions;
import com.delta.finance.controller.RefundController;
import com.delta.pay.refund.OrderRefundWorkflowService;
import com.delta.system.aspect.OpLogAspect;
import com.delta.system.entity.OperationLog;
import com.delta.system.service.OperationLogService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RefundDecisionAuthorizationTest {
    @org.springframework.boot.test.context.TestConfiguration
    @EnableMethodSecurity
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    static class Policy {}

    private AnnotationConfigApplicationContext context;
    private MockMvc mvc;
    private JdbcTemplate jdbc;
    private OrderRefundWorkflowService workflow;
    private OperationLogService logs;

    @BeforeEach void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:decision_" + UUID.randomUUID()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE staff_role(code VARCHAR(20), enabled INT, permissions VARCHAR(255))");
        jdbc.execute("CREATE TABLE staff_role_member(admin_id BIGINT,role_code VARCHAR(20))");
        jdbc.update("INSERT INTO staff_role VALUES('CS',1,'[]'),('ADMIN',1,'[]')");
        workflow = mock(OrderRefundWorkflowService.class);
        logs = mock(OperationLogService.class);
        context = new AnnotationConfigApplicationContext();
        context.register(Policy.class);
        context.registerBean("staffPermissions", StaffPermissions.class, () -> new StaffPermissions(jdbc));
        context.registerBean(OpLogAspect.class, () -> new OpLogAspect(logs));
        context.registerBean(RefundController.class, () -> new RefundController(workflow, mock(CsRoutingService.class), mock(com.delta.common.membership.CustomerMembershipQuery.class)));
        context.refresh();
        mvc = MockMvcBuilders.standaloneSetup(context.getBean(RefundController.class)).build();
    }
    @AfterEach void close() {
        SecurityContextHolder.clearContext();
        context.close();
    }

    @ParameterizedTest @ValueSource(strings={"approve","reject","retry"})
    void scopedPostRequiresExplicitGrantAndLogsActualIdentity(String action) throws Exception {
        for (String role : new String[]{"CS","ADMIN"}) {
            long id = "CS".equals(role) ? 2L : 1L;
            login(role, id);
            for (String grants : new String[]{"[]","[\"*\"]"}) {
                jdbc.update("UPDATE staff_role SET permissions=? WHERE code=?", grants, role);
                assertThatThrownBy(() -> invoke(action)).hasRootCauseInstanceOf(org.springframework.security.access.AccessDeniedException.class);
            }
            verifyNoInteractions(workflow);
            jdbc.update("UPDATE staff_role SET permissions=? WHERE code=?", "[\"order.refund\"]", role);
            invoke(action);
            switch (action) {
                case "approve" -> verify(workflow).approve(eq(17L), eq(id), eq(role), any());
                case "reject" -> verify(workflow).reject(eq(17L), eq(id), eq(role), any());
                case "retry" -> verify(workflow).retry(17L, id, role);
            }
            verify(logs).save(argThat((OperationLog log) -> "refund".equals(log.getModule())
                    && role.equals(log.getOperatorType()) && Long.valueOf(id).equals(log.getOperatorId())
                    && Long.valueOf(17).equals(log.getTargetId()) && log.getDetail().contains("成功")));
            clearInvocations(workflow, logs);
        }
        login("USER", 2L);
        assertThatThrownBy(() -> invoke(action)).hasRootCauseInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verifyNoInteractions(workflow);
    }

    private void invoke(String action) throws Exception {
        mvc.perform(post("/cs/refunds/17/" + action).contentType("application/json").content("{\"note\":\"资料不符\"}"))
                .andExpect(status().isOk());
    }
    private void login(String role, long id) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                Map.of("userId", id, "userType", role), null, "ROLE_" + role));
    }
}
