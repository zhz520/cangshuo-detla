package com.delta.admin;

import com.delta.common.event.BusinessEvent;
import com.delta.common.security.service.StaffPermissions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import java.util.concurrent.*;

import com.delta.common.exception.BusinessException;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.pay.refund.OrderRefundWorkflowService;
import com.delta.pay.refund.RefundCreateRequest;
import com.delta.pay.refund.RefundDecisionPolicy;
import com.delta.pay.refund.RefundDecisionRequest;
import com.delta.pay.refund.RefundEvents;
import com.delta.pay.refund.RefundRequest;
import com.delta.pay.refund.RefundReviewRequest;
import com.delta.pay.refund.RefundStatus;
import com.delta.pay.service.PaymentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderRefundWorkflowTest {
    @Mock PaymentService payments;
    @Mock ApplicationEventPublisher events;
    @Mock CrossModuleMapper crossModuleMapper;

    private JdbcTemplate jdbc;
    private OrderRefundWorkflowService service;

    @BeforeEach
    void setUp() {
        boolean ops = MySqlTestSupport.enabled("OPS520_MYSQL");
        boolean mysql = ops || MySqlTestSupport.enabled("ORDER_REFUND_TEST_MYSQL");
        String url = mysql
                ? MySqlTestSupport.jdbcUrl(ops ? "ops520_refund_qa" : "refund_workflow_qa")
                : "jdbc:h2:mem:refund_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE";
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                url, mysql ? MySqlTestSupport.username() : "sa", mysql ? MySqlTestSupport.password() : "");
        jdbc = new JdbcTemplate(dataSource);
        if (mysql) {
            for (String table : List.of("order_progress", "order_player", "player", "order_settlement_refund", "`transaction`"))
                jdbc.execute("DROP TABLE IF EXISTS " + table);
            jdbc.execute("DROP TABLE IF EXISTS staff_role_member");
            jdbc.execute("DROP TABLE IF EXISTS staff_role");
            jdbc.execute("DROP TABLE IF EXISTS refund_request_audit");
            jdbc.execute("DROP TABLE IF EXISTS refund_request");
            jdbc.execute("DROP TABLE IF EXISTS complaint");
            jdbc.execute("DROP TABLE IF EXISTS payment");
            jdbc.execute("DROP TABLE IF EXISTS `order`");
        }
        jdbc.execute("CREATE TABLE staff_role(code VARCHAR(16) PRIMARY KEY,permissions VARCHAR(512),enabled INT)");
        jdbc.execute("CREATE TABLE staff_role_member(admin_id BIGINT PRIMARY KEY,role_code VARCHAR(16))");
        jdbc.update("INSERT INTO staff_role VALUES(?,?,1),(?,?,1)", "ADMIN", "[\"order.refund\"]", "CS", "[\"order.refund\"]");
        jdbc.execute("CREATE TABLE `order`(id BIGINT PRIMARY KEY,order_no VARCHAR(64),user_id BIGINT,cs_id BIGINT,amount DECIMAL(12,2),status VARCHAR(32),confirm_time TIMESTAMP,updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)") ;
        // Production deadlines are zone-free DATETIME, not session-zone TIMESTAMP.
        for (String column : List.of("settled INT DEFAULT 0","player_id BIGINT","auto_confirm_deadline DATETIME NULL","teammate_deadline DATETIME NULL"))
            jdbc.execute("ALTER TABLE `order` ADD " + column);
        jdbc.execute("CREATE TABLE order_progress(order_id BIGINT,type VARCHAR(30),from_status VARCHAR(20),to_status VARCHAR(20),operator_type VARCHAR(20),operator_id BIGINT,content VARCHAR(200),created_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE order_player(order_id BIGINT,player_id BIGINT,status VARCHAR(20),invite_deadline DATETIME NULL,role VARCHAR(20))");
        jdbc.execute("CREATE TABLE player(id BIGINT PRIMARY KEY,nickname VARCHAR(32))");
        jdbc.execute("CREATE TABLE `transaction`(id BIGINT PRIMARY KEY, related_order_id BIGINT, related_payment_id BIGINT, type VARCHAR(32), user_type VARCHAR(16))");
        jdbc.execute("CREATE TABLE order_settlement_refund(order_id BIGINT PRIMARY KEY,refund_amount DECIMAL(12,2))");
        jdbc.execute("CREATE TABLE payment(id BIGINT PRIMARY KEY,order_id BIGINT,biz_type VARCHAR(20),user_id BIGINT," +
                "amount DECIMAL(12,2),pay_method VARCHAR(32),status VARCHAR(32),refund_amount DECIMAL(12,2)," +
                "refund_no VARCHAR(64),refund_reason VARCHAR(255),refund_time TIMESTAMP,updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE refund_request(id BIGINT AUTO_INCREMENT PRIMARY KEY,refund_no VARCHAR(40) NOT NULL," +
                "order_id BIGINT NOT NULL,order_no VARCHAR(64) NOT NULL,user_id BIGINT NOT NULL,payment_id BIGINT," +
                "payment_method VARCHAR(32),amount DECIMAL(12,2) NOT NULL,reason VARCHAR(500) NOT NULL,status VARCHAR(32) NOT NULL," +
                "order_status_before VARCHAR(32) NOT NULL,requester_type VARCHAR(16) NOT NULL,requester_id BIGINT NOT NULL," +
                "client_request_id VARCHAR(64),cs_reviewer_id BIGINT,cs_recommendation VARCHAR(16),cs_note VARCHAR(500)," +
                "admin_id BIGINT,admin_decision VARCHAR(16),admin_note VARCHAR(500),source_type VARCHAR(32),source_id BIGINT," +
                "channel_refund_no VARCHAR(64),last_error VARCHAR(500),active_order_id BIGINT," +
                "submitted_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,cs_reviewed_at TIMESTAMP,admin_decided_at TIMESTAMP," +
                "processing_at TIMESTAMP,completed_at TIMESTAMP,created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP," +
                "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,CONSTRAINT uk_refund_active UNIQUE(active_order_id)," +
                "CONSTRAINT uk_refund_client UNIQUE(requester_type,requester_id,client_request_id))") ;
        jdbc.execute("CREATE TABLE refund_request_audit(id BIGINT AUTO_INCREMENT PRIMARY KEY,refund_request_id BIGINT," +
                "action VARCHAR(40),from_status VARCHAR(32),to_status VARCHAR(32),operator_type VARCHAR(16)," +
                "operator_id BIGINT,note VARCHAR(500),created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE complaint(id BIGINT PRIMARY KEY,order_id BIGINT,status VARCHAR(20),result VARCHAR(30)," +
                "result_reason TEXT,resolved_at TIMESTAMP)");
        jdbc.update("INSERT INTO `order`(id,order_no,user_id,cs_id,amount,status,confirm_time,updated_at) VALUES(100,'O100',7,2,100.00,'PAID',NULL,CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO payment VALUES(10,100,'ORDER',7,100.00,'BALANCE','PAID',NULL,NULL,NULL,NULL,CURRENT_TIMESTAMP)");
        ProxyFactory proxy = new ProxyFactory(new OrderRefundWorkflowService(new RefundDecisionPolicy(jdbc, new StaffPermissions(jdbc)),
                jdbc, payments, events, crossModuleMapper));
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(dataSource),
                new AnnotationTransactionAttributeSource()));
        service = (OrderRefundWorkflowService) proxy.getProxy();
    }

    @Test
    void staffSubmissionChecksLockedOrderScopeWithoutRemovingGrantedCsAccess() {
        assertThatThrownBy(() -> service.createByStaff(100L,3L,"CS",input("wrong-owner",null,"申请全额退款")))
                .isInstanceOf(BusinessException.class);
        assertThat(service.createByStaff(100L,2L,"CS",input("right-owner",null,"申请全额退款")).getStatus())
                .isEqualTo("REQUESTED");
    }

    @Test
    void customerRequestIsIdempotentAndUnassignedCsCannotDecide() {
        assertThatThrownBy(() -> service.requestByCustomer(100L, 7L, "USER", input("req-partial", "50.00", "部分退款")))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(409))
                .hasMessageContaining("部分退款");
        RefundCreateRequest input = input("req-1", "100.00", "客户申请整单退款");
        RefundRequest first = service.requestByCustomer(100L, 7L, "USER", input);
        RefundRequest repeated = service.requestByCustomer(100L, 7L, "USER", input);

        assertThat(first.getId()).isEqualTo(repeated.getId());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refund_request WHERE order_id=100", Long.class)).isEqualTo(1L);
        assertThat(first.getStatus()).isEqualTo(RefundStatus.REQUESTED);
        assertThat(first.getAmount()).isEqualByComparingTo("100.00");
        service.submitPreliminaryReview(first.getId(), 2L, "CS", review("APPROVE", "资料完整"));
        assertThatThrownBy(() -> service.approve(first.getId(), 3L, "CS", new RefundDecisionRequest()))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(403))
                .hasMessageContaining("归属");
        verify(payments, never()).executeApprovedRefund(anyLong());
    }

    @Test
    void adminCanApproveWithoutPreReviewAndExecutesExactlyOnce() {
        RefundRequest request = service.requestByCustomer(100L, 7L, "USER", input("req-2", null, "客户申请全额退款"));
        doAnswer(invocation -> {
            jdbc.update("UPDATE payment SET status='REFUNDING',refund_amount=100.00,refund_no='P-RF-1'," +
                    "refund_reason='客户申请全额退款' WHERE id=10");
            return null;
        }).when(payments).executeApprovedRefund(request.getId());

        RefundRequest approved = service.approve(request.getId(), 1L, "ADMIN", decision("管理员终审通过"));
        RefundRequest repeated = service.approve(request.getId(), 1L, "ADMIN", decision("重复点击"));

        assertThat(approved.getStatus()).isEqualTo(RefundStatus.PROCESSING);
        assertThat(repeated.getId()).isEqualTo(request.getId());
        verify(payments, times(1)).executeApprovedRefund(request.getId());
        assertThat(jdbc.queryForObject("SELECT admin_decision FROM refund_request WHERE id=?", String.class, request.getId()))
                .isEqualTo("APPROVED");
    }

    @Test
    void amountAndOrderStateAreValidatedBeforeARequestCanBeCreated() {
        RefundCreateRequest tooLarge = input("req-3", "100.01", "申请超额退款");
        assertThatThrownBy(() -> service.requestByCustomer(100L, 7L, "USER", tooLarge))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(400))
                .hasMessageContaining("订单金额");

        RefundCreateRequest fractional = input("req-4", "1.001", "三位小数金额");
        assertThatThrownBy(() -> service.requestByCustomer(100L, 7L, "USER", fractional))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(400))
                .hasMessageContaining("两位小数");

        jdbc.update("UPDATE `order` SET status='CANCELLED' WHERE id=100");
        assertThatThrownBy(() -> service.requestByCustomer(100L, 7L, "USER", input("req-5", null, "取消订单退款")))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(409))
                .hasMessageContaining("状态不允许");
        verify(payments, never()).executeApprovedRefund(anyLong());
    }

    @Test
    void adminRejectionNeverRefundsAndReleasesTheActiveOrderLock() {
        RefundRequest request = service.requestByCustomer(100L, 7L, "USER", input("req-6", null, "客户申请退款"));
        service.submitPreliminaryReview(request.getId(), 2L, "CS", review("REJECT", "证据不足，建议驳回"));

        RefundRequest rejected = service.reject(request.getId(), 1L, "ADMIN", decision("不符合退款条件"));

        assertThat(rejected.getStatus()).isEqualTo(RefundStatus.ADMIN_REJECTED);
        assertThat(jdbc.queryForObject("SELECT active_order_id FROM refund_request WHERE id=?", Long.class, request.getId()))
                .isNull();
        verify(payments, never()).executeApprovedRefund(anyLong());
        RefundRequest second = service.requestByCustomer(100L, 7L, "USER", input("req-7", null, "补充凭证后重新申请"));
        assertThat(second.getId()).isNotEqualTo(request.getId());
    }

    @Test
    void paymentCallbacksUpdateRequestAndEmitClearSuccessOrFailureEvents() {
        RefundRequest request = service.requestByCustomer(100L, 7L, "USER", input("req-8", null, "客户申请退款"));
        jdbc.update("UPDATE refund_request SET status='PROCESSING',admin_id=1,admin_decision='APPROVED' WHERE id=?", request.getId());

        jdbc.update("INSERT INTO order_player(order_id,player_id,status,invite_deadline) VALUES(100,44,'INVITED',CURRENT_TIMESTAMP),(100,45,'ACCEPTED',NULL)");
        service.onPaymentRefunded(100L, 10L); // A payment ID alone does not prove a refund.
        assertThat(service.getRequired(request.getId()).getStatus()).isEqualTo("PROCESSING");
        jdbc.update("UPDATE payment SET status='REFUNDED',refund_amount=amount WHERE id=10");
        jdbc.update("UPDATE `order` SET status='REFUNDED' WHERE id=100");
        service.onPaymentRefunded(100L, 10L);
        service.onPaymentRefunded(100L, 10L);
        assertThat(jdbc.queryForList("SELECT status FROM order_player WHERE order_id=100 ORDER BY player_id",
                String.class)).containsExactly("RELEASED", "ACCEPTED");

        assertThat(service.getRequired(request.getId()).getStatus()).isEqualTo(RefundStatus.REFUNDED);
        assertThat(jdbc.queryForObject("SELECT active_order_id FROM refund_request WHERE id=?", Long.class, request.getId()))
                .isNull();

        jdbc.update("INSERT INTO `order`(id,order_no,user_id,cs_id,amount,status,confirm_time,updated_at) VALUES(101,'O101',8,2,88.00,'PAID',NULL,CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO payment VALUES(11,101,'ORDER',8,88.00,'WECHAT','PAID',NULL,NULL,NULL,NULL,CURRENT_TIMESTAMP)");
        RefundRequest failed = service.requestByCustomer(101L, 8L, "USER", input("req-9", null, "客户申请退款"));
        jdbc.update("UPDATE refund_request SET status='PROCESSING',admin_id=1,admin_decision='APPROVED' WHERE id=?", failed.getId());
        jdbc.update("UPDATE payment SET status='REFUND_FAILED' WHERE id=11");
        service.markPaymentFailed(101L, 11L, "支付渠道返回失败");
        assertThat(service.getRequired(failed.getId()).getStatus()).isEqualTo(RefundStatus.FAILED);

        ArgumentCaptor<BusinessEvent> captured = ArgumentCaptor.forClass(BusinessEvent.class);
        verify(events, atLeastOnce()).publishEvent(captured.capture());
        List<String> types = captured.getAllValues().stream().map(BusinessEvent::getEventType).toList();
        assertThat(types).contains(RefundEvents.SUCCEEDED, RefundEvents.FAILED);
        assertThat(captured.getAllValues()).allSatisfy(event ->
                assertThat(event.getMessage()).doesNotMatch(".*(?<![A-Z0-9])1[3-9][0-9]{9}(?![0-9]).*"));
    }

    @Test
    void adminRejectionClosesComplaintRefundAndConfirmsTheDisputedOrder(){
        jdbc.update("UPDATE `order` SET status='DISPUTED' WHERE id=100");
        jdbc.update("INSERT INTO complaint(id,order_id,status) VALUES(55,100,'PROCESSING')");

        RefundRequest request = service.createReviewedForComplaint(
                100L, 2L, new BigDecimal("100.00"), "投诉仲裁申请整单退款", 55L);
        jdbc.update("UPDATE `order` SET status='ARBITRATED' WHERE id=100");

        RefundRequest rejected = service.reject(request.getId(), 1L, "ADMIN", decision("凭证不足，不予退款"));

        assertThat(rejected.getStatus()).isEqualTo(RefundStatus.ADMIN_REJECTED);
        assertThat(jdbc.queryForObject("SELECT status FROM complaint WHERE id=55", String.class))
                .isEqualTo("RESOLVED");
        assertThat(jdbc.queryForObject("SELECT result FROM complaint WHERE id=55", String.class))
                .isEqualTo("REJECT");
        assertThat(jdbc.queryForObject("SELECT status FROM `order` WHERE id=100", String.class))
                .isEqualTo("CONFIRMED");
        verify(events).publishEvent(argThat(event -> event instanceof com.delta.common.event.OrderConfirmedEvent));
    }

    @ParameterizedTest
    @CsvSource({
            "CS,2,REQUESTED", "CS,2,CS_REVIEWING", "CS,2,CS_REVIEWED",
            "ADMIN,1,REQUESTED", "ADMIN,1,CS_REVIEWING", "ADMIN,1,CS_REVIEWED"
    })
    void directDecisionsRecordActualRoleAndId(String role, long actor, String stage) {
        RefundRequest r = pending();
        jdbc.update("UPDATE refund_request SET status=? WHERE id=?", stage, r.getId());
        assertThat(service.reject(r.getId(), actor, role, decision("资料不符")).getStatus()).isEqualTo(RefundStatus.ADMIN_REJECTED);
        service.reject(r.getId(), actor, role, decision("重复提交"));
        assertThat(audits(r.getId(), role + "_REJECT", actor, role)).isEqualTo(1);
        verifyNoInteractions(payments);

        RefundRequest next = pending();
        jdbc.update("UPDATE refund_request SET status=? WHERE id=?", stage, next.getId());
        assertThat(service.approve(next.getId(), actor, role, null).getStatus()).isEqualTo(RefundStatus.PROCESSING);
        assertThat(audits(next.getId(), role + "_APPROVE", actor, role)).isEqualTo(1);
        assertThat(audits(next.getId(), "PROCESSING", actor, role)).isEqualTo(1);
        assertThat(service.getRequired(next.getId()).getAdminId()).isEqualTo(actor);
        verify(payments).executeApprovedRefund(next.getId());
    }

    @Test
    void roleGrantAndLockedOwnerAlsoProtectReplayRetryAndPublicPool() {
        long id = pending().getId();
        for (String role : List.of("CS", "ADMIN")) {
            jdbc.update("UPDATE staff_role SET permissions='[\"*\"]' WHERE code=?", role);
            denied(id, role.equals("CS") ? 2L : 1L, role);
        }
        jdbc.update("UPDATE staff_role SET permissions='[\"order.refund\"]' WHERE code='CS'");
        denied(id, 2L, "USER");
        denied(id, 3L, "CS");
        jdbc.update("UPDATE `order` SET cs_id=NULL WHERE id=100");
        denied(id, 2L, "CS");
        assertThat(service.page(1, 10, null, null, 2L).getRecords()).singleElement()
                .satisfies(row -> assertThat(row.isDecisionInScope()).isFalse());
        jdbc.update("UPDATE `order` SET cs_id=3 WHERE id=100");
        assertThat(service.page(1, 10, null, null, 2L).getRecords()).isEmpty();
        assertThat(service.page(1, 10, null, null, 3L).getRecords()).singleElement()
                .satisfies(row -> assertThat(row.isDecisionInScope()).isTrue());
        service.reject(id, 3L, "CS", decision("资料不符"));
        denied(id, 2L, "CS");
        verifyNoInteractions(payments);
    }

    private void denied(long id, long actor, String role) {
        for (Runnable call : List.<Runnable>of(() -> service.approve(id, actor, role, null),
                () -> service.reject(id, actor, role, decision("资料不符")), () -> service.retry(id, actor, role)))
            assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class,
                    e -> assertThat(e.getCode()).isEqualTo(403));
    }

    @Test
    void paymentMismatchAndProviderExceptionRollBackDecisionAndAudit() {
        long id = pending().getId();
        jdbc.update("UPDATE payment SET status='PAYING' WHERE id=10");
        assertThatThrownBy(() -> service.approve(id, 2L, "CS", null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.reject(id, 2L, "CS", decision("申请驳回"))).isInstanceOf(BusinessException.class);
        jdbc.update("UPDATE payment SET status='PAID',order_id=101 WHERE id=10");
        assertThatThrownBy(() -> service.approve(id, 2L, "CS", null)).isInstanceOf(BusinessException.class);
        jdbc.update("UPDATE payment SET order_id=100 WHERE id=10");
        doThrow(new IllegalStateException("fixture failure")).when(payments).executeApprovedRefund(id);
        assertThatThrownBy(() -> service.approve(id, 2L, "CS", null)).isInstanceOf(IllegalStateException.class);
        assertThat(service.getRequired(id).getStatus()).isEqualTo(RefundStatus.REQUESTED);
        assertThat(service.auditTrail(id)).hasSize(1);
    }

    @Test
    void concurrentApproveAndRejectHaveExactlyOneWinner() throws Exception {
        long id = pending().getId();
        var results = race(() -> service.approve(id, 1L, "ADMIN", null),
                () -> service.reject(id, 2L, "CS", decision("资料不符")));
        assertThat(results).containsExactlyInAnyOrder(200, 409);
        int approved = audits(id, "ADMIN_APPROVE", 1L, "ADMIN");
        assertThat(approved + audits(id, "CS_REJECT", 2L, "CS")).isEqualTo(1);
        verify(payments, times(approved)).executeApprovedRefund(id);
    }

    @Test
    void concurrentApprovalsSubmitOnlyOnce() throws Exception {
        long id = pending().getId();
        assertThat(race(() -> service.approve(id, 1L, "ADMIN", null),
                () -> service.approve(id, 2L, "CS", null))).containsExactly(200, 200);
        verify(payments).executeApprovedRefund(id);
        assertThat(audits(id, "ADMIN_APPROVE", 1L, "ADMIN") + audits(id, "CS_APPROVE", 2L, "CS")).isEqualTo(1);
    }

    @Test
    void concurrentRejectionsReleaseOnlyOnceAndCannotBeRetriedAsPayments() throws Exception {
        long id = pending().getId();
        assertThat(race(() -> service.reject(id, 1L, "ADMIN", decision("资料不符")),
                () -> service.reject(id, 2L, "CS", decision("资料不符")))).containsExactly(200, 200);
        assertThat(audits(id, "ADMIN_REJECT", 1L, "ADMIN") + audits(id, "CS_REJECT", 2L, "CS")).isEqualTo(1);
        assertThatThrownBy(() -> service.retry(id, 2L, "CS")).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getCode()).isEqualTo(409));
        assertThat(service.getRequired(id).getStatus()).isEqualTo(RefundStatus.ADMIN_REJECTED);
        verifyNoInteractions(payments);
    }

    @Test
    void concurrentRetriesRespectOriginalChannelAndDoNotCreateANewPayment() throws Exception {
        jdbc.update("UPDATE payment SET pay_method='WECHAT' WHERE id=10");
        long id = pending().getId();
        jdbc.update("UPDATE refund_request SET status='FAILED',admin_decision='APPROVED',admin_id=1,channel_refund_no='qa-refund' WHERE id=?", id);
        jdbc.update("UPDATE payment SET status='REFUND_FAILED',refund_no='other',refund_amount=100 WHERE id=10");
        assertThatThrownBy(() -> service.retry(id, 2L, "CS")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.reject(id, 2L, "CS", decision("申请驳回"))).isInstanceOf(BusinessException.class);
        assertThat(service.getRequired(id).getStatus()).isEqualTo(RefundStatus.FAILED);
        jdbc.update("UPDATE payment SET refund_no='qa-refund' WHERE id=10");
        assertThat(race(() -> service.retry(id, 2L, "CS"), () -> service.retry(id, 2L, "CS"))).containsExactly(200, 200);
        assertThat(audits(id, "CS_RETRY", 2L, "CS")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM payment WHERE id=10", String.class)).isEqualTo("REFUNDING");
        assertThat(jdbc.queryForObject("SELECT refund_no FROM payment WHERE id=10", String.class)).isEqualTo("qa-refund");
        verifyNoInteractions(payments);
    }

    @Test
    void reassignmentCommittedWhileApprovalWaitsRevokesPreviousOwner() throws Exception {
        long id = pending().getId();
        var tx = new org.springframework.transaction.support.TransactionTemplate(
                new DataSourceTransactionManager(jdbc.getDataSource()));
        var entered = new CountDownLatch(1);
        var pool = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> oldOwner = tx.execute(ignored -> {
                jdbc.update("UPDATE `order` SET cs_id=3 WHERE id=100");
                var waiting = pool.submit(() -> {
                    entered.countDown();
                    try { service.approve(id, 2L, "CS", null); return 200; }
                    catch (BusinessException e) { return e.getCode(); }
                });
                try {
                    assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                    assertThatThrownBy(() -> waiting.get(250, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                } catch (InterruptedException e) { throw new AssertionError(e); }
                return waiting;
            });
            assertThat(oldOwner.get(10, TimeUnit.SECONDS)).isEqualTo(403);
            assertThat(service.getRequired(id).getStatus()).isEqualTo(RefundStatus.REQUESTED);
            assertThat(service.auditTrail(id)).hasSize(1);
            verifyNoInteractions(payments);
        } finally { pool.shutdownNow(); }
    }

    @Test
    void simultaneousStaffApprovalsPostOneRealBalanceCreditAndLedgerEntry() throws Exception {
        // Only the order repository adapter and progress notification are fixtures; the payment
        // posting, wallet lock/update, ledger mapper and synchronous refund-result listener are real.
        PaymentService posting = com.delta.pay.service.impl.RefundPostingFixture.balance(jdbc,
                event -> { if (event instanceof BusinessEvent e && "ORDER_REFUNDED".equals(e.getEventType()))
                    service.onPaymentRefunded(e.getOrderId(), null); });
        ProxyFactory proxy = new ProxyFactory(new OrderRefundWorkflowService(
                new RefundDecisionPolicy(jdbc, new StaffPermissions(jdbc)), jdbc, posting, events, crossModuleMapper));
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(jdbc.getDataSource()),
                new AnnotationTransactionAttributeSource()));
        service = (OrderRefundWorkflowService) proxy.getProxy();
        jdbc.update("UPDATE `order` SET status='IN_PROGRESS',player_id=44 WHERE id=100");
        jdbc.update("INSERT INTO player VALUES(44,'主打手'),(45,'协作打手')");
        jdbc.update("INSERT INTO order_player(order_id,player_id,status,role) VALUES" +
                "(100,44,'ACCEPTED','PRIMARY'),(100,45,'ACCEPTED','TEAMMATE'),(100,46,'INVITED','TEAMMATE')");
        String capacity = "SELECT " + com.delta.common.domain.OrderCapacity.COUNT_FOR_PLAYER + " FROM player p ORDER BY p.id";
        assertThat(jdbc.queryForList(capacity, Integer.class)).containsExactly(1, 1);
        long id = pending().getId();
        assertThat(race(() -> service.approve(id, 2L, "CS", null),
                () -> service.approve(id, 1L, "ADMIN", null))).containsExactly(200, 200);
        assertThat(service.getRequired(id).getStatus()).isEqualTo(RefundStatus.REFUNDED);
        assertThat(jdbc.queryForList(capacity, Integer.class)).containsExactly(0, 0);
        assertThat(jdbc.queryForObject("SELECT status FROM order_player WHERE player_id=46", String.class)).isEqualTo("RELEASED");
        assertThat(jdbc.queryForObject("SELECT balance FROM wallet WHERE user_id=7", BigDecimal.class)).isEqualByComparingTo("105");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM `transaction` WHERE type='REFUND' AND related_payment_id=10 " +
                "AND amount=100 AND balance_before=5 AND balance_after=105", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM payment WHERE id=10", String.class)).isEqualTo("REFUNDED");
        assertThat(jdbc.queryForObject("SELECT status FROM `order` WHERE id=100", String.class)).isEqualTo("REFUNDED");
    }

    @ParameterizedTest
    @CsvSource({"CONFIRMED,0,REJECT","CONFIRMED,1,CANCEL","REVIEWED,1,REJECT","REVIEWED,0,CANCEL"})
    void confirmedAfterSaleIsExclusiveAndResumesExactlyOnce(String original, int settled, String end) {
        jdbc.update("UPDATE `order` SET status=?,settled=?,player_id=55 WHERE id=100", original, settled);
        jdbc.update("INSERT INTO player VALUES(55,'打手甲')");
        var input = input("after-sale", null, "申请售后");
        var request = service.requestByCustomer(100L, 7L, "USER", input);
        assertThat(request.getOrderStatusBefore()).isEqualTo(original);
        assertThat(service.requestByCustomer(100L, 7L, "USER", input).getId()).isEqualTo(request.getId());
        var row = service.page(1, 10, "REQUESTED", "O100", 2L).getRecords().get(0);
        assertThat(row.getOrderStatus()).isEqualTo("REFUNDING");
        assertThat(row.getSettled()).isEqualTo(settled == 1);
        assertThat(row.getPlayerName()).isEqualTo("打手甲");
        assertThat(row.getPaymentStatus()).isEqualTo("PAID");
        assertThat(service.staffDetail(request.getId(), 2L).isDecisionInScope()).isTrue();
        assertThatThrownBy(() -> service.staffDetail(request.getId(), 3L)).isInstanceOf(BusinessException.class);
        Runnable finish = "REJECT".equals(end)
                ? () -> service.reject(request.getId(), 1L, "ADMIN", decision("核验驳回"))
                : () -> service.cancelByCustomer(request.getId(), 7L, "USER");
        finish.run();
        finish.run();
        assertThat(jdbc.queryForObject("SELECT status FROM `order` WHERE id=100 AND settled=?", String.class, settled))
                .isEqualTo(original);
        assertThat(service.auditTrail(request.getId())).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_progress", Integer.class)).isEqualTo(2);
        verifyNoInteractions(payments);
    }

    @Test
    void legacyConfirmedWithPendingRefundClosesWithoutReconfirmingOrTouchingIncome() {
        jdbc.update("UPDATE `order` SET status='CONFIRMED' WHERE id=100");
        var r = pending();
        jdbc.update("UPDATE `order` SET status='CONFIRMED' WHERE id=100"); // legacy coexistence
        service.reject(r.getId(), 1L, "ADMIN", decision("人工驳回"));
        verify(events).publishEvent(argThat(e -> e instanceof BusinessEvent b
                && RefundEvents.ADMIN_REJECTED.equals(b.getEventType())));
        verify(events, never()).publishEvent(argThat(e -> e instanceof com.delta.common.event.OrderConfirmedEvent));
    }

    @Test
    void customerCannotCancelStaffOrOtherOwnersRequestAndCannotBeatAnApprovalTwice() throws Exception {
        var r = service.createByStaff(100L, 2L, "CS", input("staff", null, "客服申请"));
        assertThatThrownBy(() -> service.cancelByCustomer(r.getId(), 7L, "USER")).isInstanceOf(BusinessException.class);
        service.reject(r.getId(), 1L, "ADMIN", decision("核验驳回"));
        var own = pending();
        assertThatThrownBy(() -> service.cancelByCustomer(own.getId(), 8L, "USER")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.cancelByCustomer(own.getId(), 7L, "PLAYER")).isInstanceOf(BusinessException.class);
        assertThat(race(() -> service.cancelByCustomer(own.getId(), 7L, "USER"),
                () -> service.approve(own.getId(), 1L, "ADMIN", null))).containsExactlyInAnyOrder(200, 409);
        String finalStatus = service.getRequired(own.getId()).getStatus();
        verify(payments, times("CANCELLED".equals(finalStatus) ? 0 : 1)).executeApprovedRefund(own.getId());
    }

    @Test
    void cancelledReviewRestoresRemainingInviteAndTeamTimeWithoutRevivingExpiredInvites() {
        LocalDateTime submitted = LocalDateTime.now().minusHours(3).withNano(0);
        jdbc.update("UPDATE `order` SET status='WAITING_TEAMMATE',teammate_deadline=? WHERE id=100", submitted.plusMinutes(20));
        var r = pending();
        jdbc.update("UPDATE refund_request SET submitted_at=? WHERE id=?", submitted, r.getId());
        jdbc.update("INSERT INTO order_player(order_id,player_id,status,invite_deadline) VALUES(100,41,'INVITED',?),(100,42,'INVITED',?)",
                submitted.plusMinutes(2), submitted.minusMinutes(1));
        service.cancelByCustomer(r.getId(), 7L, "USER");
        assertThat(jdbc.queryForObject("SELECT teammate_deadline FROM `order` WHERE id=100", LocalDateTime.class))
                .isAfter(LocalDateTime.now().plusMinutes(19));
        assertThat(jdbc.queryForObject("SELECT invite_deadline FROM order_player WHERE player_id=41", LocalDateTime.class))
                .isAfter(LocalDateTime.now().plusMinutes(1));
        assertThat(jdbc.queryForObject("SELECT invite_deadline FROM order_player WHERE player_id=42", LocalDateTime.class))
                .isEqualTo(submitted.minusMinutes(1));
    }

    @Test
    void confirmedApprovalRechecksPaymentHistoryAndNoUnrelatedComplaint() {
        jdbc.update("UPDATE `order` SET status='REVIEWED', settled=1 WHERE id=100");
        var r = pending();
        jdbc.update("INSERT INTO complaint(id,order_id,status) VALUES(98,100,'PENDING')");
        assertThatThrownBy(() -> service.approve(r.getId(), 1L, "ADMIN", null)).isInstanceOf(BusinessException.class);
        jdbc.update("UPDATE complaint SET status='RESOLVED' WHERE id=98");
        jdbc.update("UPDATE payment SET refund_amount=20 WHERE id=10");
        assertThatThrownBy(() -> service.approve(r.getId(), 1L, "ADMIN", null)).isInstanceOf(BusinessException.class);
        jdbc.update("UPDATE payment SET refund_amount=NULL WHERE id=10");
        assertThat(service.approve(r.getId(), 1L, "ADMIN", null).getStatus()).isEqualTo("PROCESSING");
        verify(payments).executeApprovedRefund(r.getId());
    }

    @Test
    void rejectionRestartsAnAlreadyOverdueConfirmationDeadlineOnce() {
        jdbc.update("UPDATE `order` SET status='COMPLETED',auto_confirm_deadline=? WHERE id=100",
                LocalDateTime.now().minusHours(2));
        var r = pending();
        when(crossModuleMapper.selectConfigValue("order.auto_confirm_hours")).thenReturn("4");
        service.reject(r.getId(), 1L, "ADMIN", decision("核验驳回"));
        LocalDateTime deadline = jdbc.queryForObject("SELECT auto_confirm_deadline FROM `order` WHERE id=100",
                LocalDateTime.class);
        // The fallback is computed by SQL CURRENT_TIMESTAMP, so use the same clock.
        LocalDateTime databaseNow = jdbc.queryForObject("SELECT CURRENT_TIMESTAMP", LocalDateTime.class);
        assertThat(deadline).isBetween(databaseNow.plusHours(3), databaseNow.plusHours(4).plusSeconds(1));
        service.reject(r.getId(), 1L, "ADMIN", decision("重复提交"));
        assertThat(jdbc.queryForObject("SELECT auto_confirm_deadline FROM `order` WHERE id=100", LocalDateTime.class))
                .isEqualTo(deadline);
    }

    @Test
    void complaintApprovalRequiresTheSameOpenComplaintAndCustomerCannotWithdrawIt() {
        jdbc.update("UPDATE `order` SET status='DISPUTED' WHERE id=100");
        jdbc.update("INSERT INTO complaint(id,order_id,status) VALUES(78,100,'PROCESSING')");
        assertThatThrownBy(this::pending).isInstanceOf(BusinessException.class);
        var r = service.createReviewedForComplaint(100L, 2L, new BigDecimal("100.00"), "投诉仲裁", 78L);
        jdbc.update("UPDATE `order` SET status='ARBITRATED' WHERE id=100");
        assertThatThrownBy(() -> service.cancelByCustomer(r.getId(), 7L, "USER")).isInstanceOf(BusinessException.class);
        assertThat(service.approve(r.getId(), 1L, "ADMIN", null).getStatus()).isEqualTo("PROCESSING");
    }

    @Test
    void guestCanCancelOnlyItsOwnUndecidedRequest() {
        var own = service.requestByCustomer(100L, 7L, "GUEST", input("guest", null, "游客申请"));
        assertThatThrownBy(() -> service.cancelByCustomer(own.getId(), 8L, "GUEST"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(404));
        assertThat(service.cancelByCustomer(own.getId(), 7L, "GUEST").getStatus()).isEqualTo("CANCELLED");
        var staff = service.createByStaff(100L, 2L, "CS", input("staff", null, "客服代建"));
        assertThatThrownBy(() -> service.cancelByCustomer(staff.getId(), 7L, "GUEST"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(403));
        service.reject(staff.getId(), 1L, "ADMIN", decision("驳回申请"));
        var approved = service.requestByCustomer(100L, 7L, "GUEST", input("second", null, "再次申请"));
        service.approve(approved.getId(), 1L, "ADMIN", null);
        assertThatThrownBy(() -> service.cancelByCustomer(approved.getId(), 7L, "GUEST"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(409));
        assertThat(service.getRequired(approved.getId()).getStatus()).isEqualTo("PROCESSING");
        assertThat(audits(approved.getId(), "CUSTOMER_CANCEL", 7L, "GUEST")).isZero();
    }

    @Test
    void guestCannotWithdrawLinkedRegisteredOwnersRequestInSharedOrderHistory() {
        when(crossModuleMapper.countGuestLink(11L, 7L)).thenReturn(1);
        var r = service.requestByCustomer(100L, 11L, "USER", input("registered", null, "注册账号申请"));
        var visible = service.historyForCustomer(100L, 7L, "GUEST").get(0);
        assertThat(com.delta.pay.refund.CustomerRefundView.from(visible, 7L, "GUEST").canCancel()).isFalse();
        assertThatThrownBy(() -> service.cancelByCustomer(r.getId(), 7L, "GUEST"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(404));
        assertThat(com.delta.pay.refund.CustomerRefundView.from(visible, 11L, "USER").canCancel()).isTrue();
        assertThat(service.cancelByCustomer(r.getId(), 11L, "USER").getStatus()).isEqualTo("CANCELLED");
        var guest = service.requestByCustomer(100L, 7L, "GUEST", input("own-guest", null, "游客申请"));
        assertThat(com.delta.pay.refund.CustomerRefundView.from(guest, 11L, "USER").canCancel()).isTrue();
        assertThat(service.cancelByCustomer(guest.getId(), 11L, "USER").getStatus()).isEqualTo("CANCELLED");
    }

    @Test
    void evenBeforeChannelDispatchGuestCannotUndoAnApprovedDecision() {
        var own = service.requestByCustomer(100L, 7L, "GUEST", input("approved", null, "游客售后"));
        jdbc.update("UPDATE refund_request SET status='ADMIN_APPROVED',admin_id=1,admin_decision='APPROVED' WHERE id=?", own.getId());
        assertThatThrownBy(() -> service.cancelByCustomer(own.getId(), 7L, "GUEST"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(409));
        assertThat(service.getRequired(own.getId()).getStatus()).isEqualTo("ADMIN_APPROVED");
        assertThat(audits(own.getId(), "CUSTOMER_CANCEL", 7L, "GUEST")).isZero();
        verifyNoInteractions(payments);
    }

    private List<Integer> race(Runnable first, Runnable second) throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var barrier = new CyclicBarrier(2);
        try {
            var futures = List.of(first, second).stream().map(action -> pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                try { action.run(); return 200; }
                catch (BusinessException e) { return e.getCode(); }
            })).toList();
            return List.of(futures.get(0).get(15, TimeUnit.SECONDS), futures.get(1).get(15, TimeUnit.SECONDS));
        } finally { pool.shutdownNow(); }
    }

    private int audits(long id, String action, long actor, String role) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM refund_request_audit WHERE refund_request_id=? " +
                "AND action=? AND operator_id=? AND operator_type=?", Integer.class, id, action, actor, role);
    }

    private RefundRequest pending() {
        return service.requestByCustomer(100L, 7L, "USER", input(null, null, "申请退款"));
    }

    private RefundCreateRequest input(String requestId, String amount, String reason) {
        RefundCreateRequest input = new RefundCreateRequest();
        input.setClientRequestId(requestId);
        input.setAmount(amount == null ? null : new BigDecimal(amount));
        input.setReason(reason);
        return input;
    }

    private RefundReviewRequest review(String recommendation, String note) {
        RefundReviewRequest review = new RefundReviewRequest();
        review.setRecommendation(recommendation);
        review.setNote(note);
        return review;
    }

    private RefundDecisionRequest decision(String note) {
        RefundDecisionRequest decision = new RefundDecisionRequest();
        decision.setNote(note);
        return decision;
    }
}
