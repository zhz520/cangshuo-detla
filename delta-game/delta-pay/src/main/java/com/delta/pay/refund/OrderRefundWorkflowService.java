package com.delta.pay.refund;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.event.BusinessEvent;
import com.delta.common.event.OrderConfirmedEvent;
import com.delta.common.order.OrderLifecycleGuard;
import com.delta.common.exception.BusinessException;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.common.utils.IdGenerator;
import com.delta.common.utils.Money;
import com.delta.pay.service.PaymentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Staff decisions share one locked workflow; preliminary review is optional. */
/** 管理退款申请、复核、出款和回退；申请与审批分离，金额以本地订单和支付记录为准。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderRefundWorkflowService {
    private static final Set<String> REFUNDABLE_ORDER_STATUSES = Set.of(
            "PAID", "ASSIGNED", "ACCEPTED", "WAITING_TEAMMATE", "IN_PROGRESS",
            "COMPLETED", "CONFIRMED", "REVIEWED", "DISPUTED", "ARBITRATED");
    private static final Set<String> STAFF_TYPES = Set.of("ADMIN", "CS");

    private static final Set<String> DECIDABLE = Set.of(
            RefundStatus.REQUESTED, RefundStatus.CS_REVIEWING, RefundStatus.CS_REVIEWED);
    private final RefundDecisionPolicy decisions;
    private final JdbcTemplate jdbc;
    private final PaymentService payments;
    private final ApplicationEventPublisher events;
    private final CrossModuleMapper crossModuleMapper;

    @Transactional(rollbackFor = Exception.class)
    public RefundRequest requestByCustomer(Long orderId, Long actorId, String actorType, RefundCreateRequest input) {
        if (!Set.of("USER", "GUEST").contains(normalizeActorType(actorType)))
            throw new BusinessException(403, "只有客户可以提交本人退款申请");
        return create(orderId, actorType, actorId, input, "CUSTOMER", null, true);
    }

    @Transactional(rollbackFor = Exception.class)
    public RefundRequest createByStaff(Long orderId, Long actorId, String actorType, RefundCreateRequest input) {
        return create(orderId, actorType, actorId, input, "STAFF", null, false);
    }

    /** Entry point used by legacy order cancellation so it can never bypass approval again. */
    @Transactional(rollbackFor = Exception.class)
    public RefundRequest requestFromCancellation(Long orderId, Long actorId, String actorType, String reason) {
        RefundCreateRequest input = new RefundCreateRequest();
        input.setReason(reason);
        return create(orderId, actorType, actorId, input, "CANCELLATION", null, false);
    }

    /** Complaint arbitration may prepare and pre-review a refund, but cannot execute it. */
    @Transactional(rollbackFor = Exception.class)
    public RefundRequest createReviewedForComplaint(Long orderId, Long csId, BigDecimal amount,
                                                     String reason, Long complaintId) {
        RefundCreateRequest input = new RefundCreateRequest();
        input.setAmount(amount);
        input.setReason(reason);
        input.setClientRequestId("complaint-" + complaintId);
        RefundRequest request = create(orderId, "CS", csId, input, "COMPLAINT", complaintId, false);
        if (RefundStatus.REQUESTED.equals(request.getStatus())) {
            RefundReviewRequest review = new RefundReviewRequest();
            review.setRecommendation("APPROVE");
            review.setNote("投诉仲裁建议退款，等待退款审批");
            request = submitPreliminaryReview(request.getId(), csId, "CS", review);
        }
        return request;
    }

    private RefundRequest create(Long orderId, String actorType, Long actorId, RefundCreateRequest input,
                                 String sourceType, Long sourceId, boolean requireOwner) {
        if (orderId == null || actorId == null) throw new BusinessException(400, "订单或操作人不能为空");
        String type = normalizeActorType(actorType);
        if (!Set.of("USER", "GUEST", "ADMIN", "CS").contains(type))
            throw new BusinessException(403, "当前角色不能申请退款");
        if (input == null) throw new BusinessException(400, "退款申请不能为空");

        OrderLifecycleGuard.lockOrder(jdbc, orderId);
        List<Map<String, Object>> orderRows = jdbc.queryForList(
                "SELECT id,order_no,user_id,cs_id,amount,status FROM `order` WHERE id=? FOR UPDATE", orderId);
        if (orderRows.isEmpty()) throw new BusinessException(404, "订单不存在");
        Map<String, Object> order = orderRows.get(0);
        long userId = number(order.get("user_id"));
        if ("CS".equals(type) && order.get("cs_id") instanceof Number cs && actorId.longValue()!=cs.longValue())
            throw new BusinessException(403,"订单已转交其他客服");
        if (requireOwner) requireOrderOwner(userId, actorId, type);

        String orderStatus = String.valueOf(order.get("status"));
        BigDecimal orderAmountPreview = money(order.get("amount"));
        BigDecimal requestedAmount = input.getAmount() == null
                ? normalizeAmount(orderAmountPreview) : normalizeAmount(input.getAmount());
        String requestedReason = normalizeReason(input.getReason());

        String clientRequestId = normalizeClientRequestId(input.getClientRequestId());
        if (clientRequestId != null) {
            RefundRequest repeated = findRequestByClientKey(type, actorId, clientRequestId);
            if (repeated != null) {
                assertSameRequest(repeated, orderId, requestedAmount, requestedReason);
                return repeated;
            }
        }

        RefundRequest active = findActive(orderId);
        if (active != null) {
            if ("COMPLAINT".equals(sourceType) && (!"COMPLAINT".equals(active.getSourceType())
                    || !java.util.Objects.equals(sourceId, active.getSourceId())))
                throw new BusinessException(409, "当前退款申请不属于该投诉");
            return active;
        }
        if (!REFUNDABLE_ORDER_STATUSES.contains(orderStatus))
            throw new BusinessException(409, "当前订单状态不允许申请退款");
        if (OrderLifecycleGuard.hasBlockingRefund(jdbc, orderId))
            throw new BusinessException(409, "订单存在未核清或已成功的退款");
        requireNoOtherComplaint(orderId, "COMPLAINT".equals(sourceType) ? sourceId : null);
        Map<String, Object> payment = RefundDecisionPolicy.singleFundedPayment(jdbc, orderId);
        if (payment == null || number(payment.get("user_id")) != userId)
            throw new BusinessException(409, "订单支付或历史退款记录不一致，请人工核账");

        BigDecimal orderAmount = money(order.get("amount"));
        BigDecimal paymentAmount = money(payment.get("amount"));
        if (orderAmount.compareTo(paymentAmount) != 0)
            throw new BusinessException(409, "订单金额与实付金额不一致，请人工核账");
        BigDecimal amount = requestedAmount;
        Money.positive(amount);
        if (amount.compareTo(orderAmount) > 0) throw new BusinessException(400, "退款金额不能超过订单金额");
        if (amount.compareTo(paymentAmount) > 0) throw new BusinessException(400, "退款金额不能超过实付金额");
        if (amount.compareTo(paymentAmount) < 0)
            throw new BusinessException(409, "暂不支持部分退款，请按实付金额申请整单退款");
        String reason = requestedReason;

        LocalDateTime now = LocalDateTime.now();
        RefundRequest request = new RefundRequest();
        request.setRefundNo(IdGenerator.nextRefundNo());
        request.setOrderId(orderId);
        request.setOrderNo(String.valueOf(order.get("order_no")));
        request.setUserId(userId);
        request.setPaymentId(number(payment.get("id")));
        request.setPaymentMethod(String.valueOf(payment.get("pay_method")));
        request.setAmount(amount);
        request.setReason(reason);
        request.setStatus(RefundStatus.REQUESTED);
        request.setOrderStatusBefore(orderStatus);
        request.setRequesterType(type);
        request.setRequesterId(actorId);
        request.setClientRequestId(clientRequestId);
        request.setSourceType(sourceType);
        request.setSourceId(sourceId);
        request.setSubmittedAt(now);
        try {
            jdbc.update("INSERT INTO refund_request(refund_no,order_id,order_no,user_id,payment_id,payment_method," +
                            "amount,reason,status,order_status_before,requester_type,requester_id,client_request_id," +
                            "source_type,source_id,active_order_id,submitted_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    request.getRefundNo(), request.getOrderId(), request.getOrderNo(), request.getUserId(),
                    request.getPaymentId(), request.getPaymentMethod(), request.getAmount(), request.getReason(),
                    request.getStatus(), request.getOrderStatusBefore(), request.getRequesterType(),
                    request.getRequesterId(), request.getClientRequestId(), request.getSourceType(),
                    request.getSourceId(), request.getOrderId(), request.getSubmittedAt());
        } catch (DuplicateKeyException duplicate) {
            // The order row lock normally serializes this path. This is a final guard for replicas.
            RefundRequest existing = findActive(orderId);
            if (existing != null) return existing;
            throw new BusinessException(409, "退款申请正在处理，请刷新后重试");
        }
        // A confirmed order (even one already settled) remains eligible for after-sales, but
        // must no longer appear confirmed while this new request is open. Never change settled here.
        if (Set.of("CONFIRMED", "REVIEWED").contains(orderStatus)) {
            if (jdbc.update("UPDATE `order` SET status='REFUNDING',updated_at=CURRENT_TIMESTAMP WHERE id=? AND status=?",
                    orderId, orderStatus) != 1) throw new BusinessException(409, "售后订单状态已变化");
            orderProgress(orderId, orderStatus, "REFUNDING", type, actorId, "已确认订单申请售后");
        }
        request = getRequired(findActive(orderId).getId());
        audit(request, "SUBMIT", null, RefundStatus.REQUESTED, type, actorId, reason);
        publish(request, RefundEvents.REQUESTED, "退款申请已提交，等待审核");
        return request;
    }

    /** 锁定退款申请再进入初审；已处于初审中或完成初审时，直接返回现状。 */
    @Transactional(rollbackFor = Exception.class)
    public RefundRequest startReview(Long id, Long operatorId, String operatorType) {
        requireStaff(operatorType);
        RefundRequest request = lockForUpdate(id);
        if (RefundStatus.CS_REVIEWING.equals(request.getStatus())) return request;
        if (RefundStatus.CS_REVIEWED.equals(request.getStatus())) return request;
        requireStatus(request, Set.of(RefundStatus.REQUESTED), "只有待审核退款申请可以开始初审");
        String before = request.getStatus();
        jdbc.update("UPDATE refund_request SET status=?,cs_reviewer_id=?,updated_at=CURRENT_TIMESTAMP WHERE id=? AND status=?",
                RefundStatus.CS_REVIEWING, operatorId, id, before);
        audit(request, "CS_START_REVIEW", before, RefundStatus.CS_REVIEWING,
                normalizeActorType(operatorType), operatorId, "客服开始核验退款申请");
        request = getRequired(id);
        publish(request, RefundEvents.CS_REVIEWING, "客服正在核验退款申请");
        return request;
    }

    @Transactional(rollbackFor = Exception.class)
    public RefundRequest submitPreliminaryReview(Long id, Long operatorId, String operatorType,
                                                  RefundReviewRequest review) {
        requireStaff(operatorType);
        if (review == null) throw new BusinessException(400, "初审结果不能为空");
        String recommendation = normalizeRecommendation(review.getRecommendation());
        String note = normalizeOptionalNote(review.getNote(), "初审说明");
        if ("REJECT".equals(recommendation) && (note == null || note.length() < 2))
            throw new BusinessException(400, "建议驳回时必须填写至少2字初审说明");

        RefundRequest request = lockForUpdate(id);
        if (RefundStatus.CS_REVIEWED.equals(request.getStatus())) {
            if (recommendation.equals(request.getCsRecommendation())) return request;
            throw new BusinessException(409, "该退款申请已经提交初审");
        }
        requireStatus(request, Set.of(RefundStatus.REQUESTED, RefundStatus.CS_REVIEWING),
                "当前状态不能提交初审");
        String before = request.getStatus();
        jdbc.update("UPDATE refund_request SET status=?,cs_reviewer_id=?,cs_recommendation=?,cs_note=?," +
                        "cs_reviewed_at=CURRENT_TIMESTAMP,updated_at=CURRENT_TIMESTAMP WHERE id=? AND status=?",
                RefundStatus.CS_REVIEWED, operatorId, recommendation, note, id, before);
        audit(request, "CS_SUBMIT_REVIEW", before, RefundStatus.CS_REVIEWED,
                normalizeActorType(operatorType), operatorId,
                note == null ? "初审建议：" + recommendation : "初审建议：" + recommendation + "；" + note);
        request = getRequired(id);
        publish(request, RefundEvents.CS_REVIEWED, "客服初审已完成，等待退款审批");
        return request;
    }

    /** 先校验终审权限，再锁申请并复核状态；已批准的重复请求返回当前记录。 */
    @Transactional(rollbackFor = Exception.class)
    public RefundRequest approve(Long id, Long operatorId, String operatorType, RefundDecisionRequest decision) {
        String role = decisions.requireGrant(operatorId, normalizeActorType(operatorType));
        String note = normalizeOptionalNote(decision == null ? null : decision.getNote(), "终审说明");
        RefundRequest request = lockForUpdate(id, "CS".equals(role) ? operatorId : null);
        if (Set.of(RefundStatus.PROCESSING, RefundStatus.REFUNDED, RefundStatus.FAILED).contains(request.getStatus())
                && "APPROVED".equals(request.getAdminDecision())) return request;
        if (RefundStatus.ADMIN_APPROVED.equals(request.getStatus()) && "APPROVED".equals(request.getAdminDecision())) return request;
        requireStatus(request, DECIDABLE, "当前状态不能同意退款");
        requireApprovalScope(request, false);
        decisions.requireRefundablePayment(request);
        // admin_* are the persisted decision fields; the audit stores the actual staff role and ID.
        String before = request.getStatus();
        jdbc.update("UPDATE refund_request SET status=?,admin_id=?,admin_decision='APPROVED',admin_note=?," +
                        "admin_decided_at=CURRENT_TIMESTAMP,updated_at=CURRENT_TIMESTAMP WHERE id=? AND status=?",
                RefundStatus.ADMIN_APPROVED, operatorId, note, id, before);
        audit(request, role + "_APPROVE", before, RefundStatus.ADMIN_APPROVED, role, operatorId, note);
        request = getRequired(id);
        publish(request, RefundEvents.ADMIN_APPROVED, "退款申请已通过，准备原路退款");
        return executeApproved(request, operatorId, role, note);
    }

    private void requireApprovalScope(RefundRequest request, boolean retry) {
        Map<String, Object> order = jdbc.queryForMap("SELECT status,user_id,amount FROM `order` WHERE id=? FOR UPDATE",
                request.getOrderId());
        if (number(order.get("user_id")) != request.getUserId() || money(order.get("amount")).compareTo(request.getAmount()) != 0)
            throw new BusinessException(409, "当前订单与整单退款申请不一致，请先核账");
        String current = String.valueOf(order.get("status"));
        boolean afterSale = Set.of("CONFIRMED", "REVIEWED").contains(request.getOrderStatusBefore())
                && "REFUNDING".equals(current);
        boolean arbitration = "COMPLAINT".equals(request.getSourceType()) && "ARBITRATED".equals(current);
        if (!afterSale && !arbitration && !(retry && "REFUNDING".equals(current))
                && !request.getOrderStatusBefore().equals(current))
            throw new BusinessException(409, "申请后订单状态已变更，请先核账");
        requireNoOtherComplaint(request.getOrderId(), "COMPLAINT".equals(request.getSourceType()) ? request.getSourceId() : null);
        if (!jdbc.queryForList("SELECT id FROM refund_request WHERE order_id=? AND id<>? AND " +
                        OrderLifecycleGuard.BLOCKING_REFUND + " LIMIT 1 FOR UPDATE", Long.class,
                request.getOrderId(), request.getId()).isEmpty())
            throw new BusinessException(409, "该订单另有退款记录，请先核账");
    }

    private RefundRequest executeApproved(RefundRequest request, Long operatorId, String role, String note) {
        String before = request.getStatus();
        jdbc.update("UPDATE refund_request SET status=?,processing_at=COALESCE(processing_at,CURRENT_TIMESTAMP)," +
                        "last_error=NULL,updated_at=CURRENT_TIMESTAMP WHERE id=? AND status IN ('ADMIN_APPROVED','PROCESSING')",
                RefundStatus.PROCESSING, request.getId());
        audit(request, "PROCESSING", before, RefundStatus.PROCESSING, role, operatorId, note);
        request = getRequired(request.getId());
        publish(request, RefundEvents.PROCESSING, "退款已进入支付渠道处理中");

        return dispatchPayment(request);
    }

    private RefundRequest dispatchPayment(RefundRequest request) {
        payments.executeApprovedRefund(request.getId());
        List<Map<String, Object>> paymentRows = jdbc.queryForList(
                "SELECT refund_no,status FROM payment WHERE id=?", request.getPaymentId());
        if (!paymentRows.isEmpty()) {
            Object refundNo = paymentRows.get(0).get("refund_no");
            jdbc.update("UPDATE refund_request SET channel_refund_no=?,updated_at=CURRENT_TIMESTAMP WHERE id=?",
                    refundNo == null ? null : String.valueOf(refundNo), request.getId());
        }
        request = getRequired(request.getId());
        if (RefundStatus.REFUNDED.equals(request.getStatus())) {
            return request;
        }
        Object paymentStatus = paymentRows.isEmpty() ? null : paymentRows.get(0).get("status");
        if ("REFUND_FAILED".equals(String.valueOf(paymentStatus))) {
            markPaymentFailed(request.getOrderId(), request.getPaymentId(), "支付渠道退款失败，请核查后重试");
        }
        return getRequired(request.getId());
    }

    @Transactional(rollbackFor = Exception.class)
    public RefundRequest reject(Long id, Long operatorId, String operatorType, RefundDecisionRequest decision) {
        String role = decisions.requireGrant(operatorId, normalizeActorType(operatorType));
        String note = normalizeRequiredNote(decision == null ? null : decision.getNote(), "驳回退款必须填写说明");
        RefundRequest request = lockForUpdate(id, "CS".equals(role) ? operatorId : null);
        if (RefundStatus.ADMIN_REJECTED.equals(request.getStatus())) return request;
        requireStatus(request, DECIDABLE, "当前状态不能驳回退款");
        decisions.requireRefundablePayment(request);
        String before = request.getStatus();
        jdbc.update("UPDATE refund_request SET status=?,admin_id=?,admin_decision='REJECTED',admin_note=?," +
                        "admin_decided_at=CURRENT_TIMESTAMP,active_order_id=NULL,updated_at=CURRENT_TIMESTAMP WHERE id=? AND status=?",
                RefundStatus.ADMIN_REJECTED, operatorId, note, id, before);
        if (!closeRejectedComplaint(request, note, role, operatorId)) resumeAfterReview(request, role, operatorId);
        audit(request, role + "_REJECT", before, RefundStatus.ADMIN_REJECTED, role, operatorId, note);
        request = getRequired(id);
        publish(request, RefundEvents.ADMIN_REJECTED, "退款申请已驳回：" + note);
        return request;
    }

    @Transactional(rollbackFor = Exception.class)
    public RefundRequest cancelByCustomer(Long id, Long actorId, String actorType) {
        String type = normalizeActorType(actorType);
        if (actorId == null || !Set.of("USER", "GUEST").contains(type))
            throw new BusinessException(403, "仅客户可以撤销本人申请");
        RefundRequest request = lockForUpdate(id);
        requireOrderOwner(request.getUserId(), actorId, type);
        if (!Set.of("CUSTOMER", "CANCELLATION").contains(request.getSourceType())
                || !Set.of("USER", "GUEST").contains(request.getRequesterType()))
            throw new BusinessException(403, "只能撤销本人发起的申请");
        requireOrderOwner(request.getRequesterId(), actorId, type);
        if (RefundStatus.CANCELLED.equals(request.getStatus())) return request;
        requireStatus(request, DECIDABLE, "已审批或进入渠道的退款不能撤销");
        decisions.requireRefundablePayment(request);
        jdbc.update("UPDATE refund_request SET status=?,active_order_id=NULL,completed_at=CURRENT_TIMESTAMP," +
                "updated_at=CURRENT_TIMESTAMP WHERE id=? AND status=?", RefundStatus.CANCELLED, id, request.getStatus());
        audit(request, "CUSTOMER_CANCEL", request.getStatus(), RefundStatus.CANCELLED, type, actorId, "客户撤销退款申请");
        resumeAfterReview(request, type, actorId);
        request = getRequired(id);
        publish(request, RefundEvents.CANCELLED, "退款申请已撤销");
        return request;
    }

    @Transactional(rollbackFor = Exception.class)
    public RefundRequest retry(Long id, Long operatorId, String operatorType) {
        String role = decisions.requireGrant(operatorId, normalizeActorType(operatorType));
        RefundRequest request = lockForUpdate(id, "CS".equals(role) ? operatorId : null);
        if (!"APPROVED".equals(request.getAdminDecision()) || request.getAdminId() == null)
            throw new BusinessException(409, "只有已批准的失败退款可以重试");
        if (Set.of(RefundStatus.PROCESSING, RefundStatus.REFUNDED).contains(request.getStatus())) return request;
        requireStatus(request, Set.of(RefundStatus.FAILED), "只有失败退款可以重试");
        requireApprovalScope(request, true);
        boolean dispatch = decisions.prepareRetry(request);
        jdbc.update("UPDATE refund_request SET status=?,last_error=NULL,processing_at=CURRENT_TIMESTAMP," +
                        "updated_at=CURRENT_TIMESTAMP WHERE id=? AND status=?",
                RefundStatus.PROCESSING, id, RefundStatus.FAILED);
        audit(request, role + "_RETRY", RefundStatus.FAILED, RefundStatus.PROCESSING, role, operatorId,
                "重试已批准退款");
        publish(request, RefundEvents.PROCESSING, "退款重试已提交支付渠道");
        return dispatch ? dispatchPayment(request) : getRequired(id);
    }

    public RefundRequest getRequired(Long id) {
        List<RefundRequest> rows = jdbc.query("SELECT * FROM refund_request WHERE id=?", this::map, id);
        if (rows.isEmpty()) throw new BusinessException(404, "退款申请不存在");
        return rows.get(0);
    }

    public List<Map<String, Object>> auditTrail(Long id) {
        getRequired(id);
        return jdbc.queryForList("SELECT id,action,from_status,to_status,operator_type,operator_id,note,created_at " +
                "FROM refund_request_audit WHERE refund_request_id=? ORDER BY id", id);
    }

    public List<RefundRequest> historyForCustomer(Long orderId, Long actorId, String actorType) {
        List<Map<String, Object>> orderRows = jdbc.queryForList(
                "SELECT user_id FROM `order` WHERE id=?", orderId);
        if (orderRows.isEmpty()) throw new BusinessException(404, "订单不存在");
        requireOrderOwner(number(orderRows.get(0).get("user_id")), actorId, normalizeActorType(actorType));
        return jdbc.query("SELECT * FROM refund_request WHERE order_id=? ORDER BY created_at DESC,id DESC",
                this::map, orderId);
    }

    private static final String STAFF_FROM = " FROM refund_request r JOIN `order` o ON o.id=r.order_id";
    private static final String STAFF_JOINS = " LEFT JOIN player p ON p.id=o.player_id" +
            " LEFT JOIN payment pay ON pay.id=r.payment_id AND pay.order_id=o.id";
    private String staffSelect(Long csId) {
        return "SELECT r.*,o.status AS order_status,o.settled,o.player_id,p.nickname AS player_name," +
                "pay.status AS payment_status," + (csId == null ? "1" : "CASE WHEN o.cs_id=? THEN 1 ELSE 0 END") +
                " AS decision_scope" + STAFF_FROM + STAFF_JOINS;
    }

    private RefundRequest mapStaff(ResultSet rs, int index) throws SQLException {
        RefundRequest row = map(rs, index);
        row.setOrderStatus(rs.getString("order_status"));
        row.setSettled(rs.getBoolean("settled"));
        row.setPlayerId(nullableLong(rs, "player_id"));
        row.setPlayerName(rs.getString("player_name"));
        row.setPaymentStatus(rs.getString("payment_status"));
        row.setDecisionInScope(rs.getBoolean("decision_scope"));
        return row;
    }

    public RefundRequest staffDetail(Long id, Long csId) {
        var rows = csId == null
                ? jdbc.query(staffSelect(null) + " WHERE r.id=?", this::mapStaff, id)
                : jdbc.query(staffSelect(csId) + " WHERE r.id=? AND (o.cs_id=? OR o.cs_id IS NULL)",
                        this::mapStaff, csId, id, csId);
        if (rows.isEmpty()) throw new BusinessException(404, "退款申请不存在");
        return rows.get(0);
    }

    public Page<RefundRequest> page(int pageNum, int pageSize, String status, String orderNo, Long csId) {
        int safePage = Math.max(1, pageNum);
        int safeSize = Math.max(1, Math.min(100, pageSize));
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        java.util.ArrayList<Object> args = new java.util.ArrayList<>();
        if (status != null && !status.isBlank()) {
            where.append(" AND r.status=?");
            args.add(status.trim().toUpperCase(Locale.ROOT));
        }
        if (orderNo != null && !orderNo.isBlank()) {
            where.append(" AND r.order_no LIKE ?");
            args.add("%" + orderNo.trim().substring(0, Math.min(64, orderNo.trim().length())) + "%");
        }
        if (csId != null) {
            where.append(" AND (o.cs_id=? OR o.cs_id IS NULL)");
            args.add(csId);
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*)" + STAFF_FROM + where, Long.class, args.toArray());
        if (csId != null) args.add(0, csId);
        args.add(safeSize);
        args.add((long) (safePage - 1) * safeSize);
        List<RefundRequest> records = jdbc.query(staffSelect(csId) + where +
                " ORDER BY r.created_at DESC,r.id DESC LIMIT ? OFFSET ?", this::mapStaff, args.toArray());
        Page<RefundRequest> result = new Page<>(safePage, safeSize, total == null ? 0 : total);
        result.setRecords(records);
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public void onPaymentRefunded(Long orderId, Long paymentId) {
        RefundRequest request = lockChannelRequest(orderId, paymentId);
        if (request == null || !paymentMatches(request, "REFUNDED", true)) return;
        long id = request.getId();
        String before = request.getStatus();
        jdbc.update("UPDATE refund_request SET status=?,active_order_id=NULL,completed_at=CURRENT_TIMESTAMP," +
                        "last_error=NULL,updated_at=CURRENT_TIMESTAMP WHERE id=? AND status IN ('ADMIN_APPROVED','PROCESSING')",
                RefundStatus.REFUNDED, id);
        // REFUNDED orders no longer count towards OrderCapacity; preserve settled participant history.
        jdbc.update("UPDATE order_player SET status='RELEASED' WHERE order_id=? AND status='INVITED'", orderId);
        audit(request, "CHANNEL_SUCCESS", before, RefundStatus.REFUNDED, "SYSTEM", null, "支付渠道退款成功");
        if ("COMPLAINT".equals(request.getSourceType()) && request.getSourceId() != null) {
            jdbc.update("UPDATE complaint SET status='RESOLVED',resolved_at=CURRENT_TIMESTAMP WHERE id=? " +
                    "AND order_id=? AND status='PROCESSING'", request.getSourceId(), orderId);
        }
        request = getRequired(id);
        publish(request, RefundEvents.SUCCEEDED, "退款成功，金额 ¥" + amountText(request.getAmount()));
    }

    @Transactional(rollbackFor = Exception.class)
    public void markPaymentFailed(Long orderId, Long paymentId, String error) {
        RefundRequest request = lockChannelRequest(orderId, paymentId);
        if (request == null || !paymentMatches(request, "REFUND_FAILED", false)) return;
        long id = request.getId();
        String before = request.getStatus();
        String message = error == null || error.isBlank() ? "支付渠道退款失败" : error.substring(0, Math.min(500, error.length()));
        jdbc.update("UPDATE refund_request SET status=?,last_error=?,updated_at=CURRENT_TIMESTAMP WHERE id=?",
                RefundStatus.FAILED, message, id);
        audit(request, "CHANNEL_FAILED", before, RefundStatus.FAILED, "SYSTEM", null, message);
        request = getRequired(id);
        publish(request, RefundEvents.FAILED, message);
    }

    private RefundRequest lockChannelRequest(Long orderId, Long paymentId) {
        OrderLifecycleGuard.lockOrder(jdbc, orderId);
        List<RefundRequest> rows = jdbc.query("SELECT * FROM refund_request WHERE order_id=? " +
                        "AND status IN ('ADMIN_APPROVED','PROCESSING') ORDER BY id DESC LIMIT 1 FOR UPDATE",
                this::map, orderId);
        if (rows.isEmpty()) return null;
        RefundRequest request = rows.get(0);
        return paymentId == null || paymentId.equals(request.getPaymentId()) ? request : null;
    }

    private RefundRequest lockForUpdate(Long id) {
        return lockForUpdate(id, null);
    }

    private RefundRequest lockForUpdate(Long id, Long decisionCsId) {
        List<Long> orders = jdbc.queryForList("SELECT order_id FROM refund_request WHERE id=?", Long.class, id);
        if (orders.isEmpty()) throw new BusinessException(404, "退款申请不存在");
        // Match creation lock order, and serialize a CS decision with order reassignment.
        decisions.lockOrder(orders.get(0), decisionCsId);
        List<RefundRequest> locked = jdbc.query("SELECT * FROM refund_request WHERE id=? FOR UPDATE", this::map, id);
        if (locked.isEmpty()) throw new BusinessException(404, "退款申请不存在");
        return locked.get(0);
    }

    private RefundRequest findActive(Long orderId) {
        List<RefundRequest> rows = jdbc.query(
                "SELECT * FROM refund_request WHERE active_order_id=? FOR UPDATE", this::map, orderId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private RefundRequest findRequestByClientKey(String type, Long actorId, String clientRequestId) {
        List<RefundRequest> rows = jdbc.query(
                "SELECT * FROM refund_request WHERE requester_type=? AND requester_id=? AND client_request_id=? " +
                        "ORDER BY id DESC LIMIT 1 FOR UPDATE", this::map, type, actorId, clientRequestId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private void assertSameRequest(RefundRequest repeated, Long orderId, BigDecimal amount, String reason) {
        if (!orderId.equals(repeated.getOrderId()) || amount.compareTo(repeated.getAmount()) != 0
                || !reason.equals(repeated.getReason()))
            throw new BusinessException(409, "幂等键已用于不同的退款申请");
        if (RefundStatus.ACTIVE.contains(repeated.getStatus()) || RefundStatus.REFUNDED.equals(repeated.getStatus())) return;
        throw new BusinessException(409, "该幂等请求已经结束，如需再次申请请生成新请求号");
    }

    private void requireNoOtherComplaint(Long orderId, Long linkedComplaint) {
        var open = jdbc.queryForList("SELECT id FROM complaint WHERE order_id=? AND " +
                OrderLifecycleGuard.OPEN_COMPLAINT + " FOR UPDATE", Long.class, orderId);
        if (linkedComplaint != null && !open.contains(linkedComplaint))
            throw new BusinessException(409, "关联投诉不属于该订单或已结束");
        if (open.stream().anyMatch(id -> !id.equals(linkedComplaint)))
            throw new BusinessException(409, "请在进行中的投诉内处理退款");
    }

    /** Resume only the same stage. Preserve time remaining at submission; never reopen expired invitations. */
    private void resumeAfterReview(RefundRequest request, String role, Long actorId) {
        Long orderId = request.getOrderId();
        if (OrderLifecycleGuard.hasBlockingClaim(jdbc, orderId)) return;
        String before = request.getOrderStatusBefore();
        if (!REFUNDABLE_ORDER_STATUSES.contains(before)) return;
        if (jdbc.update("UPDATE `order` SET status=?,updated_at=CURRENT_TIMESTAMP WHERE id=? AND status='REFUNDING'",
                before, orderId) == 1)
            orderProgress(orderId, "REFUNDING", before, role, actorId, "退款申请已结束，恢复原订单状态");
        String current = jdbc.queryForObject("SELECT status FROM `order` WHERE id=? FOR UPDATE", String.class, orderId);
        if (!before.equals(current)) return;
        LocalDateTime since = request.getSubmittedAt();
        if (since == null) return;
        long seconds = Math.max(0, java.time.Duration.between(since, LocalDateTime.now()).getSeconds());
        if ("COMPLETED".equals(current)) {
            int hours = 48;
            try {
                int configured = Integer.parseInt(crossModuleMapper.selectConfigValue("order.auto_confirm_hours"));
                if (configured > 0 && configured <= 720) hours = configured;
            } catch (NumberFormatException ignored) { /* unset or invalid: use order default */ }
            jdbc.update("UPDATE `order` SET auto_confirm_deadline=CASE WHEN auto_confirm_deadline>? " +
                    "THEN TIMESTAMPADD(SECOND,?,auto_confirm_deadline) ELSE TIMESTAMPADD(HOUR,?,CURRENT_TIMESTAMP) END " +
                    "WHERE id=?", since, seconds, hours, orderId);
        }
        if ("WAITING_TEAMMATE".equals(current))
            jdbc.update("UPDATE `order` SET teammate_deadline=TIMESTAMPADD(SECOND,?,teammate_deadline) " +
                    "WHERE id=? AND teammate_deadline>=?", seconds, orderId, since);
        if (Set.of("ASSIGNED", "ACCEPTED", "WAITING_TEAMMATE", "IN_PROGRESS").contains(current))
            jdbc.update("UPDATE order_player SET invite_deadline=TIMESTAMPADD(SECOND,?,invite_deadline) " +
                    "WHERE order_id=? AND status='INVITED' AND invite_deadline>=?", seconds, orderId, since);
    }

    private void orderProgress(Long orderId, String from, String to, String role, Long actor, String message) {
        jdbc.update("INSERT INTO order_progress(order_id,type,from_status,to_status,operator_type,operator_id,content,created_at) " +
                "VALUES(?,'STATUS_CHANGE',?,?,?,?,?,CURRENT_TIMESTAMP)", orderId, from, to, role, actor, message);
    }

    private boolean closeRejectedComplaint(RefundRequest request, String note, String role, Long actorId) {
        if (!"COMPLAINT".equals(request.getSourceType()) || request.getSourceId() == null) return false;
        int complaintUpdated = jdbc.update(
                "UPDATE complaint SET status='RESOLVED',result='REJECT'," +
                        "result_reason=CASE WHEN result_reason IS NULL OR result_reason='' THEN ? " +
                        "ELSE CONCAT(result_reason,'；',?) END,resolved_at=CURRENT_TIMESTAMP " +
                        "WHERE id=? AND order_id=? AND status='PROCESSING'",
                "退款申请已驳回：" + note, "退款申请已驳回：" + note, request.getSourceId(), request.getOrderId());
        if (complaintUpdated == 0 || OrderLifecycleGuard.hasBlockingClaim(jdbc, request.getOrderId())) return true;
        int confirmed = jdbc.update("UPDATE `order` SET status='CONFIRMED',confirm_time=COALESCE(confirm_time,CURRENT_TIMESTAMP)," +
                "updated_at=CURRENT_TIMESTAMP WHERE id=? AND status='ARBITRATED'", request.getOrderId());
        if (confirmed > 0) {
            orderProgress(request.getOrderId(), "ARBITRATED", "CONFIRMED", role, actorId, "投诉退款驳回，订单确认");
            events.publishEvent(new OrderConfirmedEvent(this, request.getOrderId(), role));
        }
        return true;
    }

    private boolean paymentMatches(RefundRequest request, String expectedStatus, boolean requireAmount) {
        if (request.getPaymentId() == null) return false;
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT status,refund_amount,refund_no FROM payment WHERE id=? AND order_id=? AND user_id=? " +
                        "AND biz_type='ORDER' AND amount=? AND pay_method=? FOR UPDATE", request.getPaymentId(), request.getOrderId(),
                request.getUserId(), request.getAmount(), request.getPaymentMethod());
        if (rows.isEmpty() || !expectedStatus.equals(String.valueOf(rows.get(0).get("status")))) return false;
        if (request.getChannelRefundNo() != null && !request.getChannelRefundNo().equals(rows.get(0).get("refund_no"))) return false;
        if (!requireAmount) return true;
        Object refunded = rows.get(0).get("refund_amount");
        return refunded != null && money(refunded).compareTo(request.getAmount()) == 0;
    }

    private void requireOrderOwner(long ownerId, long actorId, String actorType) {
        if (ownerId == actorId) return;
        if ("USER".equals(actorType) && crossModuleMapper.countGuestLink(actorId, ownerId) > 0) return;
        throw new BusinessException(404, "订单不存在");
    }

    private void requireStaff(String operatorType) {
        if (!STAFF_TYPES.contains(normalizeActorType(operatorType)))
            throw new BusinessException(403, "只有管理员或客服可以审核退款");
    }

    private void requireStatus(RefundRequest request, Set<String> allowed, String message) {
        if (!allowed.contains(request.getStatus())) throw new BusinessException(409, message);
    }

    private String normalizeActorType(String actorType) {
        return actorType == null ? "" : actorType.trim().toUpperCase(Locale.ROOT);
    }

    private String normalizeRecommendation(String value) {
        String normalized = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("APPROVE", "REJECT").contains(normalized))
            throw new BusinessException(400, "初审建议必须为 APPROVE 或 REJECT");
        return normalized;
    }

    private BigDecimal normalizeAmount(BigDecimal value) {
        try {
            return value.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException error) {
            throw new BusinessException(400, "退款金额最多保留两位小数");
        }
    }

    private String normalizeReason(String value) {
        String reason = value == null ? "" : value.trim();
        if (reason.length() < 2 || reason.length() > 500)
            throw new BusinessException(400, "退款原因须为2至500字");
        return reason;
    }

    private String normalizeClientRequestId(String value) {
        if (value == null || value.isBlank()) return null;
        String id = value.trim();
        if (id.length() > 64) throw new BusinessException(400, "请求编号不能超过64字");
        return id;
    }

    private String normalizeOptionalNote(String value, String label) {
        if (value == null || value.isBlank()) return null;
        String note = value.trim();
        if (note.length() > 500) throw new BusinessException(400, label + "不能超过500字");
        return note;
    }

    private String normalizeRequiredNote(String value, String message) {
        String note = normalizeOptionalNote(value, "终审说明");
        if (note == null || note.length() < 2) throw new BusinessException(400, message);
        return note;
    }

    private void audit(RefundRequest request, String action, String from, String to,
                       String operatorType, Long operatorId, String note) {
        jdbc.update("INSERT INTO refund_request_audit(refund_request_id,action,from_status,to_status," +
                        "operator_type,operator_id,note) VALUES(?,?,?,?,?,?,?)",
                request.getId(), action, from, to, operatorType, operatorId,
                note == null ? null : note.substring(0, Math.min(500, note.length())));
    }

    private void publish(RefundRequest request, String eventType, String message) {
        events.publishEvent(BusinessEvent.refund(this, eventType, "USER", request.getUserId(), request.getOrderId(),
                message + "（退款单 " + request.getRefundNo() + "，订单 " + request.getOrderNo() + "）", request.getId()));
    }

    private RefundRequest map(ResultSet rs, int rowNum) throws SQLException {
        RefundRequest request = new RefundRequest();
        request.setId(rs.getLong("id"));
        request.setRefundNo(rs.getString("refund_no"));
        request.setOrderId(rs.getLong("order_id"));
        request.setOrderNo(rs.getString("order_no"));
        request.setUserId(rs.getLong("user_id"));
        request.setPaymentId(nullableLong(rs, "payment_id"));
        request.setPaymentMethod(rs.getString("payment_method"));
        request.setAmount(rs.getBigDecimal("amount"));
        request.setReason(rs.getString("reason"));
        request.setStatus(rs.getString("status"));
        request.setOrderStatusBefore(rs.getString("order_status_before"));
        request.setRequesterType(rs.getString("requester_type"));
        request.setRequesterId(rs.getLong("requester_id"));
        request.setClientRequestId(rs.getString("client_request_id"));
        request.setCsReviewerId(nullableLong(rs, "cs_reviewer_id"));
        request.setCsRecommendation(rs.getString("cs_recommendation"));
        request.setCsNote(rs.getString("cs_note"));
        request.setAdminId(nullableLong(rs, "admin_id"));
        request.setAdminDecision(rs.getString("admin_decision"));
        request.setAdminNote(rs.getString("admin_note"));
        request.setSourceType(rs.getString("source_type"));
        request.setSourceId(nullableLong(rs, "source_id"));
        request.setChannelRefundNo(rs.getString("channel_refund_no"));
        request.setLastError(rs.getString("last_error"));
        request.setSubmittedAt(timestamp(rs, "submitted_at"));
        request.setCsReviewedAt(timestamp(rs, "cs_reviewed_at"));
        request.setAdminDecidedAt(timestamp(rs, "admin_decided_at"));
        request.setProcessingAt(timestamp(rs, "processing_at"));
        request.setCompletedAt(timestamp(rs, "completed_at"));
        request.setCreatedAt(timestamp(rs, "created_at"));
        request.setUpdatedAt(timestamp(rs, "updated_at"));
        return request;
    }

    private long number(Object value) {
        return ((Number) value).longValue();
    }

    private BigDecimal money(Object value) {
        return value instanceof BigDecimal decimal ? decimal : new BigDecimal(String.valueOf(value));
    }

    private Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private LocalDateTime timestamp(ResultSet rs, String column) throws SQLException {
        java.sql.Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toLocalDateTime();
    }

    private String amountText(BigDecimal amount) {
        return amount == null ? "0.00" : amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
