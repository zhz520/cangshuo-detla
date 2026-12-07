package com.delta.admin.service;

import com.delta.common.exception.BusinessException;
import com.delta.common.security.service.StaffPermissions;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.common.security.filter.JwtAuthenticationFilter;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantDefinition;
import com.delta.common.tenant.TenantRegistry;
import com.delta.system.service.SysConfigService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import com.delta.order.dto.CreateOrderRequest;
import com.delta.order.entity.Order;
import com.delta.order.service.OrderService;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

// 后台订单写操作在服务层复核实例与管理员权限，并把订单状态检查、变更和操作审计放在同一事务。
@Service
@RequiredArgsConstructor
public class AdminOrderManagement {
    public enum Action { ASSIGN_CS, ASSIGN_PLAYER, CANCEL, DELETE }
    public interface StrictInput {
        @JsonAnySetter default void unknown(String key, Object value) {
            throw new IllegalArgumentException("不支持的订单字段");
        }
    }
    public record Manual(@NotNull @Positive Long userId, @NotNull @Positive Long productId, @Positive Long skuId,
                         @Size(max=128) String gameAccount, @Size(max=64) String contact,
                         @Size(max=500) String remark, @Positive Integer quantity,
                         @jakarta.validation.constraints.Pattern(regexp = "^[a-f0-9]{64}$") String noticeRevision,
                         @jakarta.validation.constraints.DecimalMin("0.01") @jakarta.validation.constraints.DecimalMax("1000000")
                         @jakarta.validation.constraints.Digits(integer=7,fraction=2) java.math.BigDecimal amount) implements StrictInput {
        public Manual(Long userId, Long productId, Long skuId, String gameAccount, String contact, String remark) {
            this(userId, productId, skuId, gameAccount, contact, remark, null, null, null);
        }
    }
    public record Note(@NotNull @Size(max=500) String previousRemark,
                       @NotNull @Size(max=500) String remark) implements StrictInput {}
    public record Batch(@NotNull Action action, @NotEmpty @Size(max=50) List<@Positive @NotNull Long> ids,
                        Long targetId) implements StrictInput {}

    private final OrderService orders;
    private final JdbcTemplate jdbc;
    private final StaffPermissions permissions;
    private final com.delta.common.order.SkuStock stock;
    private final com.delta.order.service.CouponRedemptionService coupons;

    private final ObjectProvider<TenantRegistry> registries;
    private final SysConfigService configs;

    private boolean validInstance(Authentication auth) {
        TenantRegistry registry = registries.getIfAvailable();
        if (registry == null) return false;
        String id = TenantContext.currentIdOrNull();
        var principal = SecurityUtils.getLoginUser();
        if (registry.isSharedEnabled()) {
            return id != null && id.equals(principal.get("tenantId"))
                    && registry.findById(id).filter(TenantDefinition::active).isPresent();
        }
        // No fall-through from a broken shared deployment. Only the project's dedicated connection pools qualify.
        var source = jdbc.getDataSource();
        if (!(source instanceof com.alibaba.druid.pool.DruidDataSource || source instanceof com.zaxxer.hikari.HikariDataSource)
                || !registry.allTenants().isEmpty() || id != null || principal.containsKey("tenantId")
                || auth.getDetails() != JwtAuthenticationFilter.VerifiedSession.STANDALONE) return false;
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs)) return false;
        // Server name only selects from the platform's trusted registration; never trust a forwarded tenant/header.
        var registration = configs.currentWebUrls();
        return registration != null && registration.requestOrigin(attrs.getRequest().getServerName()) != null;
    }

    private long admin() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth.getAuthorities().stream().noneMatch(a->"ROLE_ADMIN".equals(a.getAuthority()))
                || !"ADMIN".equals(SecurityUtils.getUserType()) || !validInstance(auth))
            throw new BusinessException(403,"无权管理当前租户的订单");
        long actor = SecurityUtils.getUserId();
        var grants = permissions.forStaff(actor,"ADMIN");
        if (grants.contains("demo.read") || !(grants.contains("*") || grants.contains("order.manage")))
            throw new BusinessException(403,"当前角色不可管理订单");
        if (jdbc.queryForList("SELECT id FROM admin WHERE id=? AND status=1 AND deleted=0 AND role IN ('ADMIN','BOTH')",Long.class,actor).isEmpty())
            throw new BusinessException(403,"管理员账号不可用");
        return actor;
    }

    // 人工录单沿用商品下单规则，只创建待支付单，不生成支付流水。
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Order create(Manual input) {
        long actor = admin();
        CreateOrderRequest request = new CreateOrderRequest();
        request.setProductId(input.productId());
        request.setSkuId(input.skuId());
        request.setQuantity(input.quantity());
        request.setNoticeRevision(input.noticeRevision());
        request.setAmount(input.amount());
        request.setGameAccount(input.gameAccount());
        request.setContact(input.contact());
        request.setRemark(input.remark());
        Order order = orders.createManualOrder(input.userId(), request, actor);
        audit(actor, order.getId(), "人工建单", "MANUAL / PENDING_PAYMENT");
        return order;
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void edit(long id, Note note) {
        long actor = admin();
        Order order = locked(id);
        requireState(order, Set.of("PENDING_PAYMENT"));
        guardMoney(order, false);
        if (!Objects.equals(order.getRemark(),note.previousRemark()))
            throw conflict(id,"备注已变更，请刷新");
        jdbc.update("UPDATE `order` SET remark=?,updated_at=CURRENT_TIMESTAMP WHERE id=?",note.remark(),id);
        audit(actor, id, "编辑备注", "更新非资金字段 remark");
    }

    /** Dedicated single-order rescue; the batch endpoint never overrides a customer's designation. */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void assignSingle(Long orderId, Long playerId) {
        executeBatch(new Batch(Action.ASSIGN_PLAYER, List.of(orderId), playerId), true);
    }

    // 批量动作按订单编号锁定并先核对整批；产生账务的订单永久保留在运营列表中。
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void batch(Batch input) {
        executeBatch(input, false);
    }

    private void executeBatch(Batch input, boolean allowDesignationOverride) {
        long actor = admin();
        if (input == null || input.action()==null || input.ids()==null || input.ids().isEmpty()
                || input.ids().size()>50 || input.ids().stream().anyMatch(i->i==null || i<=0))
            throw new BusinessException(400,"每次请选择 1 至 50 个有效订单");
        var ids = new TreeSet<>(input.ids());
        if (ids.size()!=input.ids().size()) throw new BusinessException(400,"请勿重复选择订单");
        Action action = input.action();
        Long target = input.targetId();
        if ((action==Action.ASSIGN_CS && (target==null || target<0))
                || (action==Action.ASSIGN_PLAYER && (target==null || target<=0))
                || ((action==Action.CANCEL || action==Action.DELETE) && target!=null))
            throw new BusinessException(400,"操作目标无效");
        List<Order> rows = new ArrayList<>();
        // All rows belong to the authenticated tenant's datasource. No caller-supplied tenant/owner.
        for (long id : ids) {
            Order order = locked(id);
            requireState(order, switch (action) {
                case ASSIGN_CS -> Set.of("PENDING_PAYMENT","PAID","ASSIGNED");
                case ASSIGN_PLAYER -> Set.of("PAID","ASSIGNED");
                case CANCEL -> Set.of("PENDING_PAYMENT");
                case DELETE -> Set.of("PENDING_PAYMENT","CANCELLED");
            });
            boolean dispatched = Set.of("PAID","ASSIGNED").contains(order.getStatus());
            guardMoney(order, dispatched);
            if (action==Action.ASSIGN_PLAYER && !allowDesignationOverride && order.getDesignatedPlayerId()!=null
                    && !target.equals(order.getDesignatedPlayerId())) throw conflict(id,"批量指派不可覆盖已指定打手的订单，请单独改派");
            rows.add(order);
        }
        if (action==Action.ASSIGN_CS && target>0 && jdbc.queryForList(
                "SELECT id FROM admin WHERE id=? AND role IN ('CS','BOTH') AND status=1 AND deleted=0 FOR UPDATE",
                Long.class,target).isEmpty()) throw new BusinessException(400,"客服未启用或不存在");
        for (Order order : rows) {
            long id = order.getId();
            switch (action) {
                case ASSIGN_CS -> orders.assignCs(id, target, actor);
                case ASSIGN_PLAYER -> orders.assignOrder(id, target, "ADMIN", actor);
                case CANCEL -> orders.cancelPendingByAdmin(id, actor);
                case DELETE -> {
                    if ("PENDING_PAYMENT".equals(order.getStatus())) orders.cancelPendingByAdmin(id, actor);
                    else if ("CANCELLED".equals(order.getStatus())) {
                        stock.releaseCancelled(id);
                        coupons.release(id);
                    }
                    if (jdbc.update("UPDATE `order` SET deleted=1,updated_at=CURRENT_TIMESTAMP WHERE id=? AND deleted=0",id)!=1)
                        throw conflict(id,"删除失败，请刷新");
                }
            }
            audit(actor, id, action.name(), "原状态="+order.getStatus()+(target==null?"":"；目标ID="+target));
        }
    }

    private Order locked(long id) {
        Order order = orders.getById(id); // OrderServiceImpl: FOR UPDATE inside the current transaction. Financial readers still see archived rows.
        if (order==null || !Integer.valueOf(0).equals(order.getArchived()) || order.getUserId()==null) throw new BusinessException(404,"订单不存在或不可访问："+id);
        return order;
    }

    private void requireState(Order row, Set<String> states) {
        if (!states.contains(row.getStatus()) || row.getAcceptTime()!=null || row.getStartTime()!=null
                || row.getCompleteTime()!=null || row.getConfirmTime()!=null || !Integer.valueOf(0).equals(row.getSettled())
                || row.getSettleTime()!=null || row.getSettleAmount()!=null
                || (row.getPlayerId()!=null && !"ASSIGNED".equals(row.getStatus())))
            throw conflict(row.getId(),"订单已进入履约、结算或不允许此操作的状态");
    }

    /** The parent lock is also acquired by both balance and channel payment creation. Never close or rewrite a payment. */
    private void guardMoney(Order o, boolean dispatch) {
        long id = o.getId();
        var refunds = jdbc.queryForList("SELECT status FROM refund_request WHERE order_id=? FOR UPDATE",String.class,id);
        if (!refunds.isEmpty() && (!dispatch || refunds.stream().anyMatch(s->!Set.of("ADMIN_REJECTED","REJECTED","CANCELLED").contains(s))))
            throw conflict(id,"有退款记录或退款正在审批");
        var payments = jdbc.queryForList("SELECT status,biz_type,user_id,amount,refund_amount,refund_no,refund_time FROM payment WHERE order_id=? ORDER BY id FOR UPDATE",id);
        int paid = 0;
        for (var p : payments) {
            boolean refundInstruction = p.get("refund_no")!=null || p.get("refund_time")!=null
                    || p.get("refund_amount") instanceof java.math.BigDecimal r && r.signum()!=0;
            if (dispatch && "CLOSED".equals(p.get("status")) && !refundInstruction) continue;
            if (!dispatch || !"ORDER".equals(p.get("biz_type")) || !"PAID".equals(p.get("status"))
                    || !(p.get("user_id") instanceof Number owner) || !o.getUserId().equals(owner.longValue())
                    || !(p.get("amount") instanceof java.math.BigDecimal amount) || o.getAmount().compareTo(amount)!=0
                    || refundInstruction)
                throw conflict(id,"存在支付、退款或在途资金记录");
            paid++;
        }
        if (dispatch && paid!=1) throw conflict(id,"未找到唯一匹配的实付记录");
        com.delta.common.order.OrderLifecycleGuard.requireUnbookedFulfillment(jdbc, id);
        if (!dispatch && !jdbc.queryForList("SELECT id FROM `transaction` WHERE related_order_id=? LIMIT 1 FOR UPDATE",Long.class,id).isEmpty())
            throw conflict(id,"已有资金流水、待结算或结算记录");
    }

    private BusinessException conflict(long id, String msg) { return new BusinessException(409,"订单 #"+id+"："+msg); }

    private void audit(long actor, long id, String action, String detail) {
        if (jdbc.update("INSERT INTO operation_log(module,operation,operator_type,operator_id,target_type,target_id,detail) VALUES('order',?,'ADMIN',?,'order',?,?)",
                action,actor,id,detail)!=1) throw new IllegalStateException("订单操作审计写入失败");
    }
}
