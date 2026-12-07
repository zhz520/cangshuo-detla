package com.delta.order.service.impl;

import com.delta.order.service.OrderTeamShares;
import com.delta.common.order.OrderLifecycleGuard;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.delta.common.chat.service.ChatSessionService;
import com.delta.common.chat.util.ChatParticipantId;
import com.delta.common.customer.CsRoutingService;
import com.delta.common.enums.OrderStatusEnum;
import com.delta.common.event.BusinessEvent;
import com.delta.common.event.OrderConfirmedEvent;
import com.delta.common.exception.BusinessException;
import com.delta.common.tenant.TenantKeyEncoder;
import com.delta.common.utils.ImageListUtils;
import com.delta.order.dto.CreateOrderRequest;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderPlayer;
import com.delta.order.entity.OrderProgress;
import com.delta.order.mapper.OrderMapper;
import com.delta.order.service.OrderAcceptanceRefund;
import com.delta.order.service.OrderAssignmentRules;
import com.delta.order.service.OrderDispatchRelease;
import com.delta.order.service.OrderPlayerService;
import com.delta.order.service.OrderProgressService;
import com.delta.order.service.OrderService;
import com.delta.product.entity.Product;
import com.delta.product.service.ProductService;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** 管理待支付订单与履约状态迁移；客户、客服和打手入口分别携带操作者身份。 */
@Service
@RequiredArgsConstructor
public class OrderServiceImpl extends ServiceImpl<OrderMapper, Order> implements OrderService {
    private final OrderProgressService orderProgressService;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final OrderPlayerService orderPlayerService;
    private final ProductService productService;
    private final ChatSessionService chatSessionService;
    private final org.springframework.data.redis.core.StringRedisTemplate redisTemplate;
    @Autowired(required = false) private TenantKeyEncoder tenantKeys;
    private final ApplicationEventPublisher eventPublisher;
    private final com.delta.common.mapper.CrossModuleMapper crossModuleMapper;
    private final SysConfigService sysConfigService;
    private final com.delta.common.security.service.VerificationService verification;
    private final com.delta.order.service.OrderPricingService orderPricing;
    private final com.delta.order.service.CouponRedemptionService couponRedemption;
    @Autowired(required = false) private com.delta.order.service.FlashSaleService flashSale;
    @Autowired(required = false)
    private CsRoutingService csRouting;
    private final com.delta.product.service.ProductSkuService skus;
    private final com.delta.common.order.SkuStock skuStock;

    @Override
    public Order getById(java.io.Serializable id) {
        if(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            return getOne(new LambdaQueryWrapper<Order>().eq(Order::getId,id).last("FOR UPDATE"));
        return super.getById(id);
    }

    /** 从已解析的买家和请求创建待支付订单；同一事务重算报价、占用库存并关联优惠。 */
    @Override
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Order createOrder(Long userId, CreateOrderRequest req) {
        return createPending(PendingOrderCheckout.online(userId), req, null);
    }

    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY, rollbackFor = Exception.class)
    public Order createBatchChildOrder(Long userId, CreateOrderRequest req, String batchNo) {
        return createPending(PendingOrderCheckout.online(userId), req, batchNo);
    }

    @Override
    public void enrichOrderMetadata(List<Order> orders) {
        OrderCheckoutMetadata.enrich(jdbc, orders);
    }

    @Override
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Order createManualOrder(Long userId, CreateOrderRequest req, Long adminId) {
        return createPending(PendingOrderCheckout.manual(userId, adminId), req, null);
    }

    private Order createPending(PendingOrderCheckout checkout, CreateOrderRequest req, String batchNo) {
        Long userId = checkout.userId();
        checkout.validateRequest(req, jdbc, sysConfigService);
        // Serialize checkout with the first SKU publication and SKU/flash-sale edits.
        if (flashSale != null) flashSale.prepareProductForOrder(req.getProductId());
        skus.lockForOrder(req.getProductId());
        Product product = productService.getById(req.getProductId());
        if (product == null) throw new BusinessException("商品不存在");
        if (product.getStatus() != 1) throw new BusinessException("商品已下架");
        String noticeRevision = com.delta.product.service.ProductNotice.requireAcknowledged(product.getId(),
                product.getPreOrderNotice(), req.getNoticeRevision());
        Long assignedCsId = csRouting == null ? null : csRouting.resolveForProduct(product.getId());
        var quote = checkout.quoteForCreation(orderPricing, req, batchNo != null);
        if (req.getFlashActivityId() != null && !req.getFlashActivityId().equals(quote.getFlashActivityId()))
            throw new BusinessException(409, "秒杀活动已变化或结束，请返回商品页");
        if (quote.isFlashSale() && !jdbc.queryForList(
                "SELECT id FROM `user` WHERE id=? AND is_guest=1", Long.class, userId).isEmpty())
            throw new BusinessException(403, "请登录正式账号后参加秒杀");
        LocalDateTime now = LocalDateTime.now();

        // 1.1 限购校验：按商品设置的周期限制重复购买
        checkout.checkPurchaseLimit(product, now, crossModuleMapper);

        // 2. 重新核算商品价与打手涨价，绝不信任客户端传入的金额或比例。
        BigDecimal serverPrice = checkout.acceptedPrice(req, quote);
        var flashReservation = flashSale == null ? null : flashSale.reserveIfActive(userId, req.getProductId());
        if (quote.isFlashSale() != (flashReservation != null) || flashReservation != null &&
                (!Long.valueOf(flashReservation.activityId()).equals(quote.getFlashActivityId()) ||
                        quote.getBaseAmount().compareTo(flashReservation.price()) != 0))
            throw new BusinessException(409,"秒杀状态已变化，请重新核对报价");

        // 3. 构建订单
        var draft = PendingOrderDraft.from(userId, req, product, quote, serverPrice, noticeRevision, assignedCsId, now, sysConfigService);
        Order order = draft.order();
        order.setOrderSource(checkout.source());
        int payDeadlineMinutes = draft.payDeadlineMinutes();
        if(!save(order)) throw new IllegalStateException("订单保存失败");
        if(quote.getSkuId()!=null) skuStock.hold(order.getId(),quote.getSkuId(),product.getId(),quote.getQuantity());
        if (flashSale != null) flashSale.attachOrder(flashReservation, order.getId());
        OrderCheckoutMetadata.persist(jdbc, order, assignedCsId, batchNo);
        if (quote.getCouponId() != null) couponRedemption.lock(userId, quote.getCouponId(), order.getId());
        BigDecimal csRate=new BigDecimal(sysConfigService.getConfigValue("settlement.cs_rate","0"));
        if(csRate.signum()<0||csRate.compareTo(BigDecimal.ONE)>0)throw new BusinessException("客服提成比例无效");
        jdbc.update("INSERT INTO order_finance_snapshot(order_id,cs_rate,cs_id) VALUES (?,?,?)",order.getId(),csRate,assignedCsId);
        addProgress(order.getId(), null, OrderStatusEnum.PENDING_PAYMENT.name(), checkout.operatorType(),
                checkout.operatorId(), checkout.progressContent());

        OrderCheckoutMetadata.registerTimeout(redisTemplate, namespaced("order:pay_timeout:" + order.getId()),
                order, payDeadlineMinutes);

        return order;
    }

    /** 只允许本人取消；未支付走库存回补，已支付且未接单转退款申请，不直接出款。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelOrder(Long orderId, Long userId) {
        Order order = getById(orderId);
        if (order == null || !userId.equals(order.getUserId())) throw new BusinessException(404, "订单不存在");
        String status = order.getStatus();
        if (OrderStatusEnum.PENDING_PAYMENT.name().equals(status)) {
            cancelPending(order, "USER", userId, "用户取消订单");
        } else if (OrderStatusEnum.PAID.name().equals(status) && order.getPlayerId() == null) {
            // 已支付但未接单：只创建退款申请，必须经客服初审和管理员终审后才能退款。
            eventPublisher.publishEvent(new BusinessEvent(this, "ORDER_CANCEL_REFUND",
                    "USER", userId, orderId, "用户申请订单退款，等待客服初审"));
        } else if (OrderStatusEnum.ASSIGNED.name().equals(status)) {
            // 终审前保留当前指派关系；管理员驳回时订单仍可继续履约。
            eventPublisher.publishEvent(new BusinessEvent(this, "ORDER_CANCEL_REFUND",
                    "USER", userId, orderId, "用户申请订单退款（已指派），等待客服初审"));
        } else {
            throw new BusinessException("当前状态不允许取消");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelPendingByAdmin(Long id, Long adminId) {
        Order order = getById(id);
        validateStatus(order, OrderStatusEnum.PENDING_PAYMENT);
        cancelPending(order, "ADMIN", adminId, "管理员取消待支付订单");
    }

    private void cancelPending(Order order, String role, Long actor, String reason) {
        Long id = order.getId();
        transition(order, OrderStatusEnum.CANCELLED, role, actor, reason);
        couponRedemption.release(id);
        skuStock.releaseCancelled(id);
        // A rolled-back batch must not remove the timeout of a still payable order.
        String key = namespaced("order:pay_timeout:" + id);
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { redisTemplate.delete(key); }
                    });
        } else redisTemplate.delete(key);
        eventPublisher.publishEvent(new BusinessEvent(this, "ORDER_CANCELLED", "USER", order.getUserId(), id, "订单已取消"));
    }

    private String namespaced(String key) { return tenantKeys == null ? key : tenantKeys.key(key); }

    @Override
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void designateByCustomer(Long orderId, Long playerId, Long customerId, String customerType) {
        if (customerId == null || !("USER".equals(customerType) || "GUEST".equals(customerType)))
            throw new BusinessException(403, "仅订单客户可指定打手");
        if (playerId == null || playerId <= 0) throw new BusinessException(400, "请选择打手");
        Order order = getById(orderId);
        requireVisibleOrder(order);
        if (!customerId.equals(order.getUserId()) && !("USER".equals(customerType) && order.getUserId() != null
                && crossModuleMapper.countGuestLink(customerId, order.getUserId()) > 0))
            throw new BusinessException(404, "订单不存在");
        if (!"PAID".equals(order.getStatus()) || order.getPlayerId() != null)
            throw new BusinessException(409, "订单已分配或状态已变化，请刷新");
        if (!OrderDispatchRelease.canGrabAfterRelease(this, orderId, playerId))
            throw new BusinessException(409, "该打手的原指派已解除，请联系平台重新指派");
        assignOrder(orderId, playerId, customerType, customerId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void assignOrder(Long orderId, Long playerId) {
        assignOrder(orderId, playerId, "SYSTEM", null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void assignOrder(Long orderId, Long playerId, String operatorType, Long operatorId) {
        Order order = getById(orderId);
        requireVisibleOrder(order);
        OrderAssignmentRules.requireAssignable(order);
        if ("CS".equalsIgnoreCase(operatorType)) {
            // The controller's scope check may predate a simultaneous admin reassignment.
            // csId is not a mapped entity field; read its current value under the parent lock.
            order.setCsId(jdbc.queryForObject("SELECT cs_id FROM `order` WHERE id=? FOR UPDATE",Long.class,orderId));
        }
        OrderAssignmentRules.requireStaffAssignmentScope(order,operatorType,operatorId);
        OrderAssignmentRules.requireVerifiablePrimary(order, playerId);
        OrderLifecycleGuard.requireFulfillable(jdbc, orderId);
        OrderLifecycleGuard.requireUnbookedFulfillment(jdbc, orderId);
        String currentStatus = order.getStatus();
        Long previousPlayerId = order.getPlayerId();
        Long designatedPlayerId = order.getDesignatedPlayerId();
        boolean reassign = OrderStatusEnum.ASSIGNED.name().equals(currentStatus);
        if (reassign && previousPlayerId != null && previousPlayerId.equals(playerId)) {
            throw new BusinessException("订单已指派给该打手，无需重复指派");
        }
        OrderAssignmentRules.requireNotParticipating(orderPlayerService,orderId,playerId);
        // 与自主接单共用打手行锁，确保下班操作和并发指派不会绕过接单限制。
        if (crossModuleMapper.lockActivePlayer(playerId) == null) {
            throw new BusinessException("目标打手状态不可用，无法指派");
        }
        OrderAssignmentRules.requireRequestedLevel(order, () -> crossModuleMapper.selectPlayerLevelForUpdate(playerId));
        boolean customerSelection = "USER".equals(operatorType) || "GUEST".equals(operatorType);
        if (customerSelection) {
            BigDecimal paidRate = order.getPriceIncreaseRate() == null ? BigDecimal.ZERO : order.getPriceIncreaseRate();
            if (orderPricing.reassignmentRate(orderId, playerId).compareTo(paidRate) > 0)
                throw new BusinessException(400, "所选打手需要加价，请在下单时选择该打手");
        }
        OrderAssignmentRules.requireCapacity(crossModuleMapper, sysConfigService, playerId);
        boolean clearedDesignated = order.getDesignatedPlayerId() != null && !order.getDesignatedPlayerId().equals(playerId);
        order.setPlayerId(playerId);
        order.setAssignTime(LocalDateTime.now());
        if (clearedDesignated) order.setDesignatedPlayerId(null);
        String normalizedOperatorType = normalizeAssignOperatorType(operatorType);
        if(operatorId!=null&&java.util.Set.of("ADMIN","CS").contains(normalizedOperatorType))jdbc.update("UPDATE order_finance_snapshot SET cs_id=COALESCE(cs_id,(SELECT cs_id FROM `order` WHERE id=?),?) WHERE order_id=?",orderId,"CS".equals(normalizedOperatorType) ? operatorId : null,orderId);
        String progressContent = buildAssignProgressContent(normalizedOperatorType, reassign)
                + (clearedDesignated ? "（已解除原指定打手）" : "");
        LocalDateTime now = LocalDateTime.now();
        if (previousPlayerId != null && !previousPlayerId.equals(playerId))
            OrderDispatchRelease.rememberFormer(orderPlayerService, orderId, previousPlayerId, now);
        if (clearedDesignated && !designatedPlayerId.equals(previousPlayerId))
            OrderDispatchRelease.rememberFormer(orderPlayerService, orderId, designatedPlayerId, now);
        if (!update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Order>()
                .eq(Order::getId, orderId)
                .set(Order::getPlayerId, playerId)
                .set(Order::getAssignTime, order.getAssignTime())
                .set(clearedDesignated || customerSelection, Order::getDesignatedPlayerId, customerSelection ? playerId : null)
                .set(Order::getStatus, OrderStatusEnum.ASSIGNED.name())
                .set(Order::getUpdatedAt, now))) throw new BusinessException(409, "订单指派未保存");
        addProgress(order.getId(), currentStatus, OrderStatusEnum.ASSIGNED.name(),
                normalizedOperatorType, operatorId, progressContent);
        if (previousPlayerId != null && !previousPlayerId.equals(playerId)) {
            eventPublisher.publishEvent(new BusinessEvent(this, "ORDER_REASSIGNED",
                    "PLAYER", previousPlayerId, orderId, "订单已被重新指派给其他打手"));
        }
        if (clearedDesignated && !designatedPlayerId.equals(previousPlayerId)) {
            eventPublisher.publishEvent(new BusinessEvent(this, "ORDER_REASSIGNED",
                    "PLAYER", designatedPlayerId, orderId, "客户指定订单已改派"));
        }
        if (clearedDesignated && order.getUserId() != null) {
            eventPublisher.publishEvent(new BusinessEvent(this, "ORDER_REASSIGNED",
                    "USER", order.getUserId(), orderId, "原指定打手暂无法接单，平台已为您重新指派打手"));
        }
        // 通知打手有新指派订单
        eventPublisher.publishEvent(new BusinessEvent(this, "ORDER_ASSIGNED",
                "PLAYER", playerId, orderId, reassign ? "您有一笔重新指派的订单，请确认" : "您有一笔新的指派订单，请确认"));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void assignCs(Long orderId, Long csId, Long operatorId) {
        Order order = getById(orderId);
        if (order == null) throw new BusinessException(404, "订单不存在");
        Long normalized = csId == null || csId <= 0 ? null : csId;
        if (normalized != null && (csRouting == null || !csRouting.isActiveCs(normalized))) {
            throw new BusinessException(400, "请选择启用中的客服账号");
        }
        jdbc.update("UPDATE `order` SET cs_id=?,updated_at=? WHERE id=?", normalized, LocalDateTime.now(), orderId);
        jdbc.update("UPDATE order_finance_snapshot SET cs_id=? WHERE order_id=? " +
                "AND NOT EXISTS(SELECT 1 FROM order_settlement_ledger WHERE order_id=?)", normalized, orderId, orderId);
        OrderProgress progress = new OrderProgress();
        progress.setOrderId(orderId);
        progress.setType("CS_ASSIGN");
        progress.setOperatorType("ADMIN");
        progress.setOperatorId(operatorId);
        String name = normalized == null ? "公共池" : crossModuleMapper.selectAdminNickname(normalized);
        progress.setContent("管理员将归属客服调整为：" + (name == null || name.isBlank() ? "公共池" : name));
        progress.setCreatedAt(LocalDateTime.now());
        orderProgressService.save(progress);
    }

    @Override
    @Transactional(rollbackFor = Exception.class, noRollbackFor = OrderAcceptanceRefund.AuditedDenial.class, isolation = Isolation.READ_COMMITTED)
    public void acceptOrder(Long orderId, Long playerId) {
        acceptOrder(orderId,playerId,null,null,null,null,"");
    }

    @Override
    @Transactional(rollbackFor = Exception.class, noRollbackFor = OrderAcceptanceRefund.AuditedDenial.class, isolation = Isolation.READ_COMMITTED)
    public void acceptOrder(Long orderId,Long playerId,String captchaId,String captchaCode,String device,String agent,String ip) {
            Order order = getById(orderId);
            OrderAcceptanceRefund.checkLockedOrder(order, playerId, this, jdbc);
            boolean assigned=OrderStatusEnum.ASSIGNED.name().equals(order.getStatus());
            if (!(OrderStatusEnum.PAID.name().equals(order.getStatus()) && order.getPlayerId()==null)
                    && !(assigned && playerId.equals(order.getPlayerId())))
                throw new BusinessException(409,"订单已被抢或当前状态不允许接单");
            if(order.getDesignatedPlayerId()!=null && !playerId.equals(order.getDesignatedPlayerId()))
                throw new BusinessException(403,"该订单已指定其他打手");
            if (!assigned && !OrderDispatchRelease.canGrabAfterRelease(this, orderId, playerId))
                throw new BusinessException(403, "您的原指派已解除，请等待客服重新指派");
            OrderAssignmentRules.requireVerifiablePrimary(order, playerId);
            OrderLifecycleGuard.requireFulfillable(jdbc, orderId);
            OrderAssignmentRules.requireNotParticipating(orderPlayerService,orderId,playerId);
            String playerStatus=crossModuleMapper.selectPlayerStatus(playerId);
            if(!"ACTIVE".equals(playerStatus)) throw new BusinessException(403,"打手未通过审核或账号已冻结，无法接单");
            if(!Integer.valueOf(1).equals(crossModuleMapper.selectPlayerOnline(playerId)))
                throw new BusinessException(400,"当前处于休息中，请先开启接单状态后再接单");
            if(crossModuleMapper.lockActivePlayer(playerId)==null) {
                if(!"ACTIVE".equals(crossModuleMapper.selectPlayerStatus(playerId)))
                    throw new BusinessException(403,"打手未通过审核或账号已冻结，无法接单");
                if(!Integer.valueOf(1).equals(crossModuleMapper.selectPlayerOnline(playerId)))
                    throw new BusinessException(400,"当前处于休息中，请先开启接单状态后再接单");
                throw new BusinessException(403,"打手账号状态已变化，请刷新后重试");
            }
            OrderAssignmentRules.requireRequestedLevel(order, () -> crossModuleMapper.selectPlayerLevel(playerId));
            int max=OrderAssignmentRules.maxConcurrent(sysConfigService);
            int active=OrderAssignmentRules.activeOrders(crossModuleMapper, playerId);
            if(assigned) active--; // This assigned order already occupies one slot.
            if(active>=max) throw new BusinessException(400,"您当前进行中的订单已达上限("+max+"单)");
            if(!Integer.valueOf(0).equals(crossModuleMapper.selectGrabCaptchaRequired(playerId)))
                verification.verifyGrab(playerId,orderId,device,agent,captchaId,captchaCode,ip);
            order.setPlayerId(playerId);
            order.setAcceptTime(LocalDateTime.now());

            // 创建 order_player 记录
            OrderPlayer op = new OrderPlayer();
            op.setOrderId(orderId);
            op.setPlayerId(playerId);
            op.setRole("PRIMARY");
            op.setStatus("ACCEPTED");
            op.setCreatedAt(LocalDateTime.now());
            op.setAcceptedAt(LocalDateTime.now());
            if (!orderPlayerService.save(op)) throw new BusinessException(409, "接单记录未保存");

            // 多人订单判断：如果需要多人，进入WAITING_TEAMMATE
            int requiredTeam = Math.max(0, (order.getRequiredPlayerCount() == null ? 1 : order.getRequiredPlayerCount()) - 1);
            long acceptedTeam = requiredTeam == 0 ? 0 : orderPlayerService.count(new LambdaQueryWrapper<OrderPlayer>()
                    .eq(OrderPlayer::getOrderId, orderId).eq(OrderPlayer::getRole, "TEAMMATE")
                    .eq(OrderPlayer::getStatus, "ACCEPTED"));
            if (acceptedTeam < requiredTeam) {
                order.setTeammateDeadline(LocalDateTime.now().plusHours(2));
                transition(order, OrderStatusEnum.WAITING_TEAMMATE, "PLAYER", playerId, "打手接单，等待组队");
            } else {
                transition(order, OrderStatusEnum.ACCEPTED, "PLAYER", playerId, "打手接单");
            }

            // 创建用户-打手聊天会话（编码ID：USER=1e9+id, PLAYER=2e9+id）
            chatSessionService.findOrCreate(ChatParticipantId.encodeUser(order.getUserId()), ChatParticipantId.encodePlayer(playerId));
            // 通知用户订单已被接单
            eventPublisher.publishEvent(new BusinessEvent(this, "ORDER_ACCEPTED",
                    "USER", order.getUserId(), orderId, "您的订单已被打手接单"));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void rejectAssign(Long orderId, Long playerId, String reason) {
        Order order = getById(orderId);
        requireVisibleOrder(order);
        if (!playerId.equals(order.getPlayerId())) throw new BusinessException(403, "订单不再指派给您");
        validateStatus(order, OrderStatusEnum.ASSIGNED);
        OrderLifecycleGuard.requireFulfillable(jdbc, orderId);
        OrderLifecycleGuard.requireUnbookedFulfillment(jdbc, orderId);
        boolean clearedDesignated = playerId.equals(order.getDesignatedPlayerId());
        OrderDispatchRelease.release(this, orderPlayerService, order, LocalDateTime.now());
        // 记录进度
        addProgress(orderId, order.getStatus(), OrderStatusEnum.PAID.name(),
                "PLAYER", playerId, "打手拒绝指派: " + reason + (clearedDesignated ? "（已解除原指定打手）" : ""));
        if (clearedDesignated && order.getUserId() != null) {
            eventPublisher.publishEvent(new BusinessEvent(this, "ASSIGN_REJECTED",
                    "USER", order.getUserId(), orderId, "原指定打手暂无法接单，平台正在为您重新安排打手"));
        }
        // 通知客服重新指派
        eventPublisher.publishEvent(new BusinessEvent(this, "ASSIGN_REJECTED",
                "CS", null, orderId, "打手拒绝指派，请重新分配"));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void startOrder(Long orderId, Long playerId) {
        Order order = getById(orderId);
        if (order == null) throw new BusinessException("订单不存在");
        String status = order.getStatus();
        // 允许从 ACCEPTED 或 WAITING_TEAMMATE 开始服务
        if (!OrderStatusEnum.ACCEPTED.name().equals(status) && !OrderStatusEnum.WAITING_TEAMMATE.name().equals(status)) {
            throw new BusinessException("当前状态不允许开始服务");
        }
        if (!playerId.equals(order.getPlayerId())) throw new BusinessException("只有主接打手可以开始服务");
        OrderLifecycleGuard.requireFulfillable(jdbc, orderId);
        int requiredTeam = Math.max(0, (order.getRequiredPlayerCount() == null ? 1 : order.getRequiredPlayerCount()) - 1);
        var earners = orderPlayerService.list(new LambdaQueryWrapper<OrderPlayer>()
                .eq(OrderPlayer::getOrderId, orderId).in(OrderPlayer::getRole, "TEAMMATE", "RELAY_OUT")
                .eq(OrderPlayer::getStatus, "ACCEPTED"));
        long acceptedTeam = earners.stream().filter(m -> "TEAMMATE".equals(m.getRole())).count();
        if (acceptedTeam < requiredTeam) {
            throw new BusinessException(409, "队伍尚未满员，还需" + (requiredTeam - acceptedTeam) + "名队友");
        }
        if (acceptedTeam > Math.max(1, requiredTeam)) throw new BusinessException(409, "订单队伍人数超过上限");
        OrderTeamShares.validateShares(order, earners, sysConfigService);
        // 自动作废未响应的队友邀请
        List<OrderPlayer> pendingInvites = orderPlayerService.list(
                new LambdaQueryWrapper<OrderPlayer>()
                        .eq(OrderPlayer::getOrderId, orderId)
                        .eq(OrderPlayer::getStatus, "INVITED")
                        .isNull(OrderPlayer::getReplacesParticipantId));
        for (OrderPlayer inv : pendingInvites) {
            inv.setStatus("CANCELLED");
            orderPlayerService.updateById(inv);
        }
        order.setStartTime(LocalDateTime.now());
        transition(order, OrderStatusEnum.IN_PROGRESS, "PLAYER", playerId, "开始服务");
        eventPublisher.publishEvent(new BusinessEvent(this, "ORDER_STARTED",
                "USER", order.getUserId(), orderId, "您的订单已开始服务"));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void submitPlayerProgress(Long orderId, Long playerId, String rawContent, String rawImages, boolean primaryOnly) {
        Order order = getById(orderId);
        if (order == null) throw new BusinessException(404, "订单不存在");
        if (!playerId.equals(order.getPlayerId()) && (primaryOnly || !orderPlayerService.exists(
                new LambdaQueryWrapper<OrderPlayer>().eq(OrderPlayer::getOrderId, orderId)
                        .eq(OrderPlayer::getPlayerId, playerId).eq(OrderPlayer::getRole, "TEAMMATE")
                        .eq(OrderPlayer::getStatus, "ACCEPTED")))) throw new BusinessException(403, "无权更新订单进度");
        validateStatus(order, OrderStatusEnum.IN_PROGRESS);
        OrderLifecycleGuard.requireFulfillable(jdbc, orderId);
        String content = rawContent == null ? "" : rawContent.trim();
        if (content.length() > 2000) throw new BusinessException(400, "进度内容不能超过2000字");
        String images = ImageListUtils.normalizeLocal(rawImages, 9);
        if (content.isEmpty() && images == null) throw new BusinessException(400, "请填写进度或上传图片");
        OrderProgress progress = new OrderProgress();
        progress.setOrderId(orderId);
        progress.setType("PROGRESS_UPDATE");
        progress.setOperatorType("PLAYER");
        progress.setOperatorId(playerId);
        progress.setContent(content.isEmpty() ? null : content);
        progress.setImages(images);
        progress.setCreatedAt(LocalDateTime.now());
        orderProgressService.save(progress);
        if (!primaryOnly) eventPublisher.publishEvent(new BusinessEvent(this, "PROGRESS_UPDATE",
                "USER", order.getUserId(), orderId, "打手更新了服务进度"));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void completeOrder(Long orderId, Long playerId, String endServiceImages) {
        Order order = getById(orderId);
        validateStatus(order, OrderStatusEnum.IN_PROGRESS);
        if (!playerId.equals(order.getPlayerId())) throw new BusinessException("只有主接打手可以标记完成");
        OrderLifecycleGuard.requireFulfillable(jdbc, orderId);
        String normalizedImages = normalizeImages(endServiceImages);
        if (normalizedImages == null) {
            throw new BusinessException("结束服务进度必须上传至少一张图片");
        }
        OrderProgress progress = new OrderProgress();
        progress.setOrderId(orderId);
        progress.setType("PROGRESS_UPDATE");
        progress.setOperatorType("PLAYER");
        progress.setOperatorId(playerId);
        progress.setContent("结束服务");
        progress.setImages(normalizedImages);
        progress.setCreatedAt(LocalDateTime.now());
        orderProgressService.save(progress);
        // Replacement invites may outlive start, but cannot be accepted after submission.
        jdbc.update("UPDATE order_player SET status='CANCELLED',rejected_at=NOW() "
                + "WHERE order_id=? AND role='TEAMMATE' AND status='INVITED'", orderId);
        order.setCompleteTime(LocalDateTime.now());
        int autoConfirmHours = 48;
        try {
            int configured = Integer.parseInt(sysConfigService.getConfigValue("order.auto_confirm_hours", "48"));
            if (configured > 0 && configured <= 720) autoConfirmHours = configured;
        } catch (NumberFormatException ignored) { /* 不让无效的运营配置阻断完工。 */ }
        order.setAutoConfirmDeadline(LocalDateTime.now().plusHours(autoConfirmHours));
        transition(order, OrderStatusEnum.COMPLETED, "PLAYER", playerId, "服务完成");
        // 通知用户服务已完成
        eventPublisher.publishEvent(new BusinessEvent(this, "ORDER_COMPLETED",
                "USER", order.getUserId(), orderId, "您的订单服务已完成，请在" + autoConfirmHours + "小时内确认"));
    }

    /** 复核订单归属及已完成状态，允许履约后才确认并触发结算事件。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void confirmOrder(Long orderId, Long userId) {
        Order order = getById(orderId);
        if (order == null || !userId.equals(order.getUserId())) throw new BusinessException(404, "订单不存在");
        validateStatus(order, OrderStatusEnum.COMPLETED);
        requireConfirmablePrimary(order);
        OrderLifecycleGuard.requireFulfillable(jdbc, orderId);
        order.setConfirmTime(LocalDateTime.now());
        transition(order, OrderStatusEnum.CONFIRMED, "USER", userId, "用户确认完成");
        // 发布订单确认事件，触发结算
        eventPublisher.publishEvent(new OrderConfirmedEvent(this, orderId, "USER"));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void manualConfirmOrder(Long orderId, Long operatorId, String operatorType) {
        Order order = getById(orderId);
        requireVisibleOrder(order);
        if (operatorId == null || !("ADMIN".equals(operatorType) || "CS".equals(operatorType)))
            throw new BusinessException(403, "仅工作人员可手动结单");
        String normalizedOperatorType = operatorType;
        if ("CS".equals(normalizedOperatorType)) {
            order.setCsId(jdbc.queryForObject("SELECT cs_id FROM `order` WHERE id=? FOR UPDATE", Long.class, orderId));
            OrderAssignmentRules.requireStaffAssignmentScope(order, normalizedOperatorType, operatorId);
        }
        validateStatus(order, OrderStatusEnum.COMPLETED);
        requireConfirmablePrimary(order);
        OrderLifecycleGuard.requireFulfillable(jdbc, orderId);
        order.setConfirmTime(LocalDateTime.now());
        transition(order, OrderStatusEnum.CONFIRMED, normalizedOperatorType, operatorId,
                buildManualConfirmContent(normalizedOperatorType));
        eventPublisher.publishEvent(new OrderConfirmedEvent(this, orderId, normalizedOperatorType));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void disputeOrder(Long orderId) {
        Order order = getById(orderId);
        if (order == null) throw new BusinessException("订单不存在");
        // 允许多种状态下发起投诉
        String status = order.getStatus();
        if (!OrderStatusEnum.IN_PROGRESS.name().equals(status) &&
            !OrderStatusEnum.COMPLETED.name().equals(status) &&
            !OrderStatusEnum.CONFIRMED.name().equals(status) &&
            !OrderStatusEnum.REVIEWED.name().equals(status)) {
            throw new BusinessException("当前状态不允许投诉");
        }
        transition(order, OrderStatusEnum.DISPUTED, "USER", order.getUserId(), "用户发起投诉");
        // 通知打手订单被投诉
        if (order.getPlayerId() != null) {
            eventPublisher.publishEvent(new BusinessEvent(this, "ORDER_DISPUTED",
                    "PLAYER", order.getPlayerId(), orderId, "您的订单被用户投诉，请关注处理结果"));
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void arbitrateOrder(Long orderId, String result, Long operatorId) {
        Order order = getById(orderId);
        validateStatus(order, OrderStatusEnum.DISPUTED);
        transition(order, OrderStatusEnum.ARBITRATED, "CS", operatorId, "仲裁结果: " + result);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markReviewed(Long orderId) {
        Order order = getById(orderId);
        validateStatus(order, OrderStatusEnum.CONFIRMED);
        transition(order, OrderStatusEnum.REVIEWED, "USER", order.getUserId(), "用户已评价");
    }

    private void validateStatus(Order order, OrderStatusEnum expected) {
        if (order == null) throw new BusinessException("订单不存在");
        if (!expected.name().equals(order.getStatus()))
            throw new BusinessException("当前状态不允许此操作");
    }

    private static void requireVisibleOrder(Order order) {
        if (order == null || Integer.valueOf(1).equals(order.getArchived()))
            throw new BusinessException(404, "订单不存在");
    }

    private static void requireConfirmablePrimary(Order order) {
        if (order.getPlayerId() == null) throw new BusinessException(409, "缺少履约打手，不能结单；请联系平台核对订单");
    }

    private String normalizeAssignOperatorType(String operatorType) {
        if ("ADMIN".equals(operatorType) || "CS".equals(operatorType) || "USER".equals(operatorType) || "GUEST".equals(operatorType)) {
            return operatorType;
        }
        return "SYSTEM";
    }

    private String buildAssignProgressContent(String operatorType, boolean reassign) {
        return switch (operatorType) {
            case "ADMIN" -> reassign ? "管理员重新指派打手" : "管理员指派打手";
            case "CS" -> reassign ? "客服重新指派打手" : "客服指派打手";
            case "USER", "GUEST" -> reassign ? "用户重新指定打手" : "用户指定打手";
            default -> reassign ? "系统重新指派打手" : "系统指派打手";
        };
    }

    private String buildManualConfirmContent(String operatorType) {
        return "ADMIN".equals(operatorType) ? "管理员手动结单" : "客服手动结单";
    }

    private String normalizeImages(String images) {
        return ImageListUtils.normalizeLocal(images, 9);
    }

    private void transition(Order order, OrderStatusEnum to, String operatorType, Long operatorId, String content) {
        String from = order.getStatus();
        order.setStatus(to.name());
        order.setUpdatedAt(LocalDateTime.now());
        updateById(order);
        addProgress(order.getId(), from, to.name(), operatorType, operatorId, content);
    }

    private void addProgress(Long orderId, String from, String to, String operatorType, Long operatorId, String content) {
        OrderProgress progress = new OrderProgress();
        progress.setOrderId(orderId);
        progress.setType("STATUS_CHANGE");
        progress.setFromStatus(from);
        progress.setToStatus(to);
        progress.setOperatorType(operatorType);
        progress.setOperatorId(operatorId);
        progress.setContent(content);
        progress.setCreatedAt(LocalDateTime.now());
        orderProgressService.save(progress);
    }
}
