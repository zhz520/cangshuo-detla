package com.delta.admin;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.delta.common.customer.CsRoutingService;
import com.delta.common.event.OrderConfirmedEvent;
import com.delta.common.exception.BusinessException;
import com.delta.cs.service.CsComplaintWorkflow;
import com.delta.order.entity.Complaint;
import com.delta.order.mapper.*;
import com.delta.order.service.ComplaintAttachmentService;
import com.delta.order.service.impl.*;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Actual appeal, process and arbitration in separate local transactions. No application or external services. */
class ComplaintAppealWorkflowTest {
    private JdbcTemplate db;
    private TransactionTemplate tx;
    private ComplaintServiceImpl complaints;
    private CsComplaintWorkflow cs;
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);

    @BeforeEach void setup() throws Exception {
        var source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER,LEVEL,TRANSACTION");
        db = new JdbcTemplate(source);
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var setup = new ResourceDatabasePopulator(new ClassPathResource("reward-schema.sql"));
        setup.setSqlScriptEncoding("UTF-8");
        setup.execute(source);
        db.execute("""
                ALTER TABLE complaint ADD (user_id BIGINT,type VARCHAR,content VARCHAR,images VARCHAR,expected_result VARCHAR,
                    result VARCHAR,refund_amount DECIMAL(10,2),result_reason VARCHAR,player_penalty VARCHAR,operator_id BIGINT,
                    resolved_at TIMESTAMP,appeal_reason VARCHAR,appeal_images VARCHAR,appeal_result VARCHAR,appeal_operator_id BIGINT,
                    appeal_resolved_at TIMESTAMP,cs_read_at TIMESTAMP,created_at TIMESTAMP,updated_at TIMESTAMP)
                """);
        var cfg = new MybatisConfiguration();
        cfg.setMapUnderscoreToCamelCase(true);
        cfg.addMapper(OrderMapper.class);
        cfg.addMapper(OrderProgressMapper.class);
        cfg.addMapper(ComplaintMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(cfg);
        var sql = new SqlSessionTemplate(factory.getObject());
        var progress = new OrderProgressServiceImpl();
        ReflectionTestUtils.setField(progress, "baseMapper", sql.getMapper(OrderProgressMapper.class));
        var orders = new OrderServiceImpl(progress, db, null, null, null, null, events, null, null, null, null, null, null, null);
        ReflectionTestUtils.setField(orders, "baseMapper", sql.getMapper(OrderMapper.class));
        var attachments = mock(ComplaintAttachmentService.class);
        complaints = new ComplaintServiceImpl(orders, db, progress, null, events, attachments);
        ReflectionTestUtils.setField(complaints, "baseMapper", sql.getMapper(ComplaintMapper.class));
        cs = new CsComplaintWorkflow(db, complaints, orders, progress, null, null, null, events, mock(CsRoutingService.class), attachments);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Map.of("userId", 81L, "userType", "CS"), null, List.of()));
    }

    @AfterEach void close() {
        SecurityContextHolder.clearContext();
        if (db != null) db.execute("SHUTDOWN");
    }

    private void seed(String orderState, String complaintState, String originalResult) {
        db.update("UPDATE `order` SET status=?,player_id=1 WHERE id=200", orderState);
        db.update("INSERT INTO complaint(id,order_id,user_id,player_id,status,result) VALUES(1,200,7,1,?,?)",
                complaintState, originalResult);
    }

    private String state(String table) {
        return db.queryForObject("SELECT status FROM " + table + " WHERE id=?", String.class, table.equals("complaint") ? 1 : 200);
    }

    private void appeal() {
        var body = new Complaint();
        body.setAppealReason("重新审理");
        tx.executeWithoutResult(t -> complaints.appealComplaint(complaints.getById(1L), body, 7L, "USER"));
    }

    private int resolve(String result) {
        var body = new Complaint();
        body.setResult(result);
        return tx.execute(t -> cs.resolve(1L, body).getCode());
    }

    @Test void redoAppealCanBeProcessedAndRejectedExactlyOnce() {
        seed("ACCEPTED", "RESOLVED", "REDO");
        appeal();
        assertThat(state("`order`")).isEqualTo("DISPUTED");
        assertThat(state("complaint")).isEqualTo("APPEALING");
        int processed = tx.execute(t -> cs.process(1L).getCode());
        assertThat(processed).isEqualTo(200);
        assertThat(resolve("REJECT")).isEqualTo(200);
        assertThat(resolve("REJECT")).isEqualTo(409);
        assertThat(state("`order`")).isEqualTo("CONFIRMED");
        assertThat(state("complaint")).isEqualTo("RESOLVED");
        assertThat(db.queryForList("SELECT CONCAT(from_status,'->',to_status) FROM order_progress WHERE order_id=200 ORDER BY id", String.class))
                .containsExactly("ACCEPTED->DISPUTED", "DISPUTED->ARBITRATED", "ARBITRATED->CONFIRMED");
        verify(events).publishEvent(any(OrderConfirmedEvent.class));
    }

    @Test void unsettledRejectionCanBeAppealedForRedoWithoutKeepingTheOldCompletionDeadline() {
        seed("CONFIRMED", "RESOLVED", "REJECT");
        db.update("UPDATE `order` SET start_time=NOW(),complete_time=NOW(),auto_confirm_deadline=NOW(),confirm_time=NOW() WHERE id=200");
        appeal();
        assertThat(resolve("REDO")).isEqualTo(200);
        assertThat(state("complaint")).isEqualTo("RESOLVED");
        assertThat(db.queryForObject("SELECT status FROM `order` WHERE id=200 AND start_time IS NULL AND complete_time IS NULL "
                + "AND auto_confirm_deadline IS NULL AND confirm_time IS NULL", String.class)).isEqualTo("ACCEPTED");
        verify(events, never()).publishEvent(any(OrderConfirmedEvent.class));
    }

    @ParameterizedTest @ValueSource(strings = {"CANCELLED", "REFUNDED"})
    void openTicketCannotConfirmATerminalOrder(String terminal) {
        seed(terminal, "PROCESSING", "REDO");
        assertThat(resolve("REJECT")).isEqualTo(409);
        assertThat(state("`order`")).isEqualTo(terminal);
        assertThat(state("complaint")).isEqualTo("PROCESSING");
        verifyNoInteractions(events);
    }

    @Test void existingRefundBlocksBothCreationPathsAndCsRejection() {
        seed("COMPLETED", "RESOLVED", "REJECT");
        db.update("INSERT INTO refund_request(order_id,status) VALUES(200,'PROCESSING')");
        var body = new Complaint();
        body.setOrderId(200L);
        body.setUserId(7L);
        assertThatThrownBy(() -> tx.executeWithoutResult(t -> complaints.createComplaint(body, 7L, "USER")))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(409));
        int created = tx.execute(t -> cs.create(body).getCode());
        assertThat(created).isEqualTo(409);
        assertThat(state("`order`")).isEqualTo("COMPLETED");
        db.update("UPDATE `order` SET status='DISPUTED' WHERE id=200");
        db.update("UPDATE complaint SET status='PROCESSING' WHERE id=1");
        assertThat(resolve("REJECT")).isEqualTo(409);
        assertThat(state("`order`")).isEqualTo("DISPUTED");
        assertThat(state("complaint")).isEqualTo("PROCESSING");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM complaint", Integer.class)).isOne();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM order_progress WHERE order_id=200", Integer.class)).isZero();
        verifyNoInteractions(events);
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void settledAppealCanCloseButCannotRedoOrPostAnotherSettlement(boolean flag) {
        seed("CONFIRMED", "RESOLVED", "REJECT");
        if (flag) db.update("UPDATE `order` SET settled=1 WHERE id=200");
        else db.update("INSERT INTO order_settlement_ledger(order_id) VALUES(200)");
        appeal();
        assertThat(resolve("REDO")).isEqualTo(409);
        assertThat(state("`order`")).isEqualTo("DISPUTED");
        assertThat(state("complaint")).isEqualTo("APPEALING");
        assertThat(resolve("REJECT")).isEqualTo(200);
        assertThat(state("complaint")).isEqualTo("RESOLVED");
        assertThat(state("`order`")).isEqualTo("CONFIRMED");
        verify(events, never()).publishEvent(any(OrderConfirmedEvent.class));
    }

    @ParameterizedTest @ValueSource(strings = {"PROCESSING", "FAILED", "REFUNDED"})
    void refundRecordPreventsReopeningEvenWithAnOtherwiseAppealableOrder(String refundStatus) {
        seed("CONFIRMED", "RESOLVED", "REJECT");
        db.update("INSERT INTO refund_request(order_id,status) VALUES(200,?)", refundStatus);
        assertThatThrownBy(this::appeal).isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(409));
        assertThat(state("`order`")).isEqualTo("CONFIRMED");
        assertThat(state("complaint")).isEqualTo("RESOLVED");
        verifyNoInteractions(events);
    }
}
