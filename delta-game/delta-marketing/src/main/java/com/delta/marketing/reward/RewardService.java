package com.delta.marketing.reward;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.delta.common.domain.PageQuery;
import com.delta.common.event.BusinessEvent;
import com.delta.common.exception.BusinessException;
import com.delta.common.utils.Money;
import com.delta.marketing.mapper.RewardMapper;
import com.delta.order.entity.Order;
import com.delta.order.service.OrderService;
import com.delta.pay.config.WxPayConfiguration;
import com.delta.pay.entity.Payment;
import com.delta.pay.service.PaymentService;
import com.delta.pay.service.RewardPaymentHook;
import com.delta.pay.service.TransactionService;
import com.delta.pay.service.WechatOfficialPayService;
import com.delta.player.entity.PlayerWallet;
import com.delta.player.service.PlayerService;
import com.delta.player.service.PlayerWalletService;
import com.delta.system.service.FeatureAuditService;
import com.delta.system.service.RewardGrabRulesService;
import com.delta.system.service.SysConfigService;
import com.delta.user.entity.Wallet;
import com.delta.user.service.UserService;
import com.delta.user.service.WalletService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

@Service
@lombok.extern.slf4j.Slf4j
@RequiredArgsConstructor
public class RewardService extends ServiceImpl<RewardMapper, Reward> implements RewardPaymentHook {
    private final OrderService orders;
    private final PlayerService players;
    private final UserService users;
    private final WalletService wallets;
    private final PlayerWalletService playerWallets;
    private final TransactionService transactions;
    private final RewardGrabRulesService rules;
    private final FeatureAuditService audit;
    private final ApplicationEventPublisher events;

    @Autowired(required = false) private PaymentService paymentService;
    @Autowired(required = false) private WxPayConfiguration wxPayConfiguration;
    @Autowired(required = false) private WechatOfficialPayService officialPay;
    @Autowired(required = false) private SysConfigService sysConfigs;
    @Autowired(required = false) private StringRedisTemplate redis;
    private RewardWechatPayments wechat;

    @jakarta.annotation.PostConstruct
    void initializeWechatPayments() {
        wechat = new RewardWechatPayments(this, orders, wallets, playerWallets, transactions, rules,
                paymentService, wxPayConfiguration, officialPay, sysConfigs, redis);
    }

    public Order ownedOrder(Long orderId, Long userId, boolean lock) {
        var query = new LambdaQueryWrapper<Order>().eq(Order::getId, orderId).eq(Order::getUserId, userId);
        if (lock) query.last("FOR UPDATE");
        Order order = orders.getOne(query);
        if (order == null) throw new BusinessException(404, "订单不存在");
        return order;
    }

    String unavailable(Order order, Long userId, RewardGrabRulesService.Rules rule) {
        if (!rule.rewardEnabled()) return "打赏功能暂未开启";
        if (!Set.of("COMPLETED", "CONFIRMED", "REVIEWED").contains(order.getStatus())) return "订单完成后才可打赏";
        if (order.getPlayerId() == null) return "订单没有服务打手";
        if (order.getCompleteTime() == null || order.getCompleteTime().plusDays(rule.validDays()).isBefore(LocalDateTime.now())) return "已超过打赏有效期";
        var player = players.getById(order.getPlayerId());
        var user = users.getById(userId);
        if (player == null || user == null || Integer.valueOf(1).equals(user.getIsGuest())
                || !Integer.valueOf(1).equals(user.getStatus()) || !"ACTIVE".equals(player.getStatus())) return "打赏账号不可用";
        if (Objects.equals(player.getOpenid(), user.getOpenid()) && player.getOpenid() != null && !player.getOpenid().isBlank()
                || player.getPhone() != null && !player.getPhone().isBlank() && player.getPhone().equals(user.getPhone())) return "不能给自己打赏";
        return null;
    }

    public IPage<RewardReceipt> receipts(PageQuery page, Long identity, boolean received) {
        var query = new LambdaQueryWrapper<Reward>();
        if (received) query.eq(Reward::getPlayerId, identity);
        else query.eq(Reward::getUserId, identity);
        return page(new Page<Reward>(page.getPageNum(), page.getPageSize()), query.orderByDesc(Reward::getId))
                .convert(RewardReceipt::from);
    }

    public RewardReceipt receivedForOrder(Long orderId, Long playerId) {
        if (orders.count(new LambdaQueryWrapper<Order>().eq(Order::getId, orderId).eq(Order::getPlayerId, playerId)) == 0)
            throw new BusinessException(404, "订单不存在");
        return RewardReceipt.from(getOne(new LambdaQueryWrapper<Reward>().eq(Reward::getOrderId, orderId).eq(Reward::getPlayerId, playerId)));
    }

    public Map<String, Object> options(Long orderId, Long userId) {
        Order order = ownedOrder(orderId, userId, false);
        var rule = rules.get();
        Reward reward = getOne(new LambdaQueryWrapper<Reward>().eq(Reward::getOrderId, orderId));
        String reason = reward == null ? unavailable(order, userId, rule) : "该订单已打赏";
        if (reason == null) reason = dailyLimit(userId, order.getPlayerId(), rule);
        List<String> allowedMethods = rule.allowedPaymentMethods();
        boolean wechatReady = allowedMethods.contains("WECHAT") && wechat.isReady();
        Map<String, Object> result = new HashMap<>();
        result.put("eligible", reason == null);
        result.put("reason", reason);
        result.put("minAmount", rule.minAmount());
        result.put("maxAmount", rule.maxAmount());
        result.put("feePercent", rule.feePercent());
        result.put("paymentMethods", allowedMethods);
        result.put("wechatPayEnabled", wechatReady);
        result.put("reward", RewardReceipt.from(reward));
        var wallet = wallets.getByUserId(userId);
        result.put("balance", wallet == null ? BigDecimal.ZERO : wallet.getBalance());
        return result;
    }

    public List<Map<String, Object>> eligibleOrders(Long playerId, Long userId) {
        var rule = rules.get();
        if (!rule.rewardEnabled() || dailyLimit(userId, playerId, rule) != null) return List.of();
        return orders.list(new LambdaQueryWrapper<Order>().eq(Order::getUserId, userId).eq(Order::getPlayerId, playerId)
                        .in(Order::getStatus, "COMPLETED", "CONFIRMED", "REVIEWED")
                        .ge(Order::getCompleteTime, LocalDateTime.now().minusDays(rule.validDays()))
                        .notInSql(Order::getId, "SELECT order_id FROM player_reward").orderByDesc(Order::getCompleteTime).last("LIMIT 20"))
                .stream().filter(o -> unavailable(o, userId, rule) == null)
                .map(o -> Map.<String, Object>of("id", o.getId(), "orderNo", o.getOrderNo(), "productName", Objects.toString(o.getProductName(), "订单"))).toList();
    }

    // Wallet locks serialize both sides' quotas. READ_COMMITTED sees the previous payer's
    // commit after the lock wait without range-locking unrelated reward rows.
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Reward pay(Long orderId, Long userId, BigDecimal amount, String requestId, String remark) {
        Money.positive(amount);
        String note = normalizeRemark(remark);
        Order order = ownedOrder(orderId, userId, true);
        // Lock order -> customer wallet -> player wallet consistently for payment and reversal.
        Wallet wallet = wallets.getByUserId(userId);
        if (wallet == null) throw new BusinessException("钱包不存在");
        // 重试只在用户、订单、金额和备注匹配时返回原结果，不能复用请求编号创建另一笔打赏。
        Reward previous = getOne(new LambdaQueryWrapper<Reward>().eq(Reward::getUserId, userId).eq(Reward::getRequestId, requestId));
        if (previous != null) {
            if (!previous.getOrderId().equals(orderId) || previous.getAmount().compareTo(amount) != 0
                    || !Objects.equals(normalizeRemark(previous.getRemark()), note)) throw new BusinessException(409, "请求编号已用于其他打赏");
            return previous;
        }
        if (count(new LambdaQueryWrapper<Reward>().eq(Reward::getOrderId, orderId)) > 0) throw new BusinessException(409, "该订单已打赏，不可重复");
        var rule = rules.get();
        if (!rule.allowedPaymentMethods().contains("BALANCE")) {
            throw new BusinessException(400, "当前未开启余额打赏，请选择其他支付方式");
        }
        String reason = unavailable(order, userId, rule);
        if (reason != null) throw new BusinessException(400, reason);
        if (amount.compareTo(rule.minAmount()) < 0 || amount.compareTo(rule.maxAmount()) > 0)
            throw new BusinessException(400, "打赏金额须在" + rule.minAmount() + "～" + rule.maxAmount() + "元之间");
        PlayerWallet pw = playerWallets.getByPlayerId(order.getPlayerId());
        if (pw == null) throw new BusinessException("打手钱包不存在，请联系客服");
        reason = dailyLimit(userId, order.getPlayerId(), rule);
        if (reason != null) throw new BusinessException(400, reason);
        if (wallet.getBalance().compareTo(amount) < 0) throw new BusinessException(400, "余额不足，请先充值");
        Reward reward = new Reward();
        reward.setRewardNo("RW" + UUID.randomUUID().toString().replace("-", ""));
        reward.setRequestId(requestId);
        reward.setUserId(userId);
        reward.setPlayerId(order.getPlayerId());
        reward.setOrderId(orderId);
        reward.setOrderNo(order.getOrderNo());
        reward.setAmount(amount);
        reward.setFeePercent(rule.feePercent());
        reward.setFee(amount.multiply(rule.feePercent()).divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP));
        reward.setIncome(amount.subtract(reward.getFee()));
        reward.setRemark(note);
        reward.setPaymentMethod("BALANCE");
        reward.setStatus("PAID");
        reward.setPendingRecovery(BigDecimal.ZERO);
        reward.setCreatedAt(LocalDateTime.now());
        reward.setUpdatedAt(reward.getCreatedAt());
        BigDecimal ub = wallet.getBalance(), pb = pw.getBalance();
        wallet.setBalance(ub.subtract(amount));
        pw.setBalance(pb.add(reward.getIncome()));
        pw.setTotalIncome(pw.getTotalIncome().add(reward.getIncome()));
        reward.setUserBalanceBefore(ub);
        reward.setUserBalanceAfter(wallet.getBalance());
        reward.setPlayerBalanceBefore(pb);
        reward.setPlayerBalanceAfter(pw.getBalance());
        if (!wallets.updateById(wallet) || !playerWallets.updateById(pw) || !save(reward))
            throw new IllegalStateException("打赏入账失败");
        transactions.record("REWARD_PAY", "USER", userId, amount.negate(), ub, wallet.getBalance(), orderId, null, null, "打赏支出 · " + reward.getRewardNo());
        transactions.record("REWARD_INCOME", "PLAYER", order.getPlayerId(), reward.getIncome(), pb, pw.getBalance(), orderId, null, null, "打赏收入 · " + order.getOrderNo() + " · " + reward.getRewardNo());
        notifyAfterCommit(new BusinessEvent(this, "打赏到账", "PLAYER", order.getPlayerId(), orderId, "收到打赏，实收¥" + reward.getIncome()));
        return reward;
    }

    public Map<String, String> prepareWechatOfficial(Long orderId, Long userId, BigDecimal amount, String requestId, String remark) {
        return wechat.prepareWechatOfficial(orderId, userId, amount, requestId, remark);
    }

    public Map<String, String> prepareWechatH5(Long orderId, Long userId, BigDecimal amount, String requestId, String remark, String clientIp) {
        return wechat.prepareWechatH5(orderId, userId, amount, requestId, remark, clientIp);
    }

    @Override public boolean onRewardPaid(Payment payment) { return wechat.onRewardPaid(payment); }
    @Override public void onRewardRefundSucceeded(Payment payment) { wechat.onRewardRefundSucceeded(payment); }
    @Override public void onRewardRefundFailed(Payment payment) { wechat.onRewardRefundFailed(payment); }

    private LambdaQueryWrapper<Reward> daily(LocalDateTime start, LocalDateTime end) {
        // Include reversed records, so reversal cannot be used to evade daily limits.
        return new LambdaQueryWrapper<Reward>().ge(Reward::getCreatedAt, start).lt(Reward::getCreatedAt, end);
    }

    String dailyLimit(Long userId, Long playerId, RewardGrabRulesService.Rules rule) {
        var start = LocalDate.now().atStartOfDay();
        var end = start.plusDays(1);
        if (count(daily(start, end).eq(Reward::getUserId, userId)) >= rule.userDailyLimit()) return "今日打赏次数已达上限";
        if (count(daily(start, end).eq(Reward::getPlayerId, playerId)) >= rule.playerDailyLimit()) return "该打手今日接收打赏次数已达上限";
        if (count(daily(start, end).eq(Reward::getPlayerId, playerId).eq(Reward::getUserId, userId)) >= rule.pairDailyLimit()) return "今日对该打手的打赏次数已达上限";
        return null;
    }

    static String normalizeRemark(String remark) {
        return remark == null || remark.isBlank() ? null : remark.strip();
    }

    void notifyAfterCommit(BusinessEvent event) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            try { events.publishEvent(event); }
            catch (RuntimeException e) { log.error("打赏通知发送失败，账务已提交", e); }
            return;
        }
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override public void afterCommit() {
                        try { events.publishEvent(event); }
                        catch (RuntimeException e) { log.error("打赏通知发送失败，账务已提交", e); }
                    }
                });
    }

    // 冲正锁定原订单、双方钱包和打赏记录；余额打赏退回余额，微信打赏扣回打手收益后原路退回微信。
    @Transactional(rollbackFor = Exception.class)
    public Reward reverse(Long id, Long adminId, String reason) {
        Reward snapshot = getById(id);
        if (snapshot == null) throw new BusinessException(404, "打赏记录不存在");
        ownedOrder(snapshot.getOrderId(), snapshot.getUserId(), true);
        Wallet wallet = wallets.getByUserId(snapshot.getUserId());
        PlayerWallet pw = playerWallets.getByPlayerId(snapshot.getPlayerId());
        Reward reward = getOne(new LambdaQueryWrapper<Reward>().eq(Reward::getId, id).last("FOR UPDATE"));
        if ("REVERSED".equals(reward.getStatus()) || "REVERSAL_REFUNDING".equals(reward.getStatus())) return reward;
        if (wallet == null || pw == null) throw new BusinessException("钱包不存在，暂不能冲正");
        String before = reward.getStatus();
        reward.setReversalReason(reason);
        reward.setReversalAdminId(adminId);
        reward.setUpdatedAt(LocalDateTime.now());
        boolean isBalance = reward.getPaymentMethod() == null || "BALANCE".equalsIgnoreCase(reward.getPaymentMethod());
        if (isBalance) {
            if (pw.getBalance().compareTo(reward.getIncome()) < 0) {
                reward.setStatus("REVERSAL_PENDING");
                reward.setPendingRecovery(reward.getIncome());
            } else {
                BigDecimal ub = wallet.getBalance(), pb = pw.getBalance();
                wallet.setBalance(ub.add(reward.getAmount()));
                pw.setBalance(pb.subtract(reward.getIncome()));
                reward.setReversalUserBalanceBefore(ub);
                reward.setReversalUserBalanceAfter(wallet.getBalance());
                reward.setReversalPlayerBalanceBefore(pb);
                reward.setReversalPlayerBalanceAfter(pw.getBalance());
                pw.setTotalIncome(pw.getTotalIncome().subtract(reward.getIncome()));
                if (!wallets.updateById(wallet) || !playerWallets.updateById(pw)) throw new IllegalStateException("冲正失败");
                transactions.record("REWARD_REFUND", "USER", reward.getUserId(), reward.getAmount(), ub, wallet.getBalance(), reward.getOrderId(), null, null, "打赏冲正退款 · " + reward.getRewardNo());
                transactions.record("REWARD_REVERSAL", "PLAYER", reward.getPlayerId(), reward.getIncome().negate(), pb, pw.getBalance(), reward.getOrderId(), null, null, "打赏冲正扣款 · " + reward.getRewardNo());
                reward.setStatus("REVERSED");
                reward.setPendingRecovery(BigDecimal.ZERO);
                reward.setReversedAt(LocalDateTime.now());
                notifyAfterCommit(new BusinessEvent(this, "打赏冲正", "USER", reward.getUserId(), reward.getOrderId(), "异常打赏已退回余额"));
                notifyAfterCommit(new BusinessEvent(this, "打赏冲正", "PLAYER", reward.getPlayerId(), reward.getOrderId(), "异常打赏已冲正扣回"));
            }
        } else {
            if (paymentService == null) throw new BusinessException(503, "支付服务不可用，暂不能发起原路退款");
            Payment linked = wechat.resolveRewardPayment(reward);
            if (linked == null) throw new BusinessException(409, "未找到关联的微信打赏支付单");
            // Never replace an ambiguous channel refund with a new refund number.
            if (!"PAID".equals(linked.getStatus()) || "REVERSAL_REFUND_FAILED".equals(before))
                throw new BusinessException(409, "请先在微信商户平台核实原退款单");
            if (pw.getBalance().compareTo(reward.getIncome()) < 0) {
                reward.setStatus("REVERSAL_PENDING");
                reward.setPendingRecovery(reward.getIncome());
                if (!updateById(reward)) throw new IllegalStateException("打赏冲正记录未保存");
                audit.record("打赏冲正", id, before, Map.of("status", reward.getStatus(), "reason", reason, "pendingRecovery", reward.getPendingRecovery()));
                return reward;
            }
            BigDecimal pb = pw.getBalance();
            pw.setBalance(pb.subtract(reward.getIncome()));
            pw.setTotalIncome(pw.getTotalIncome().subtract(reward.getIncome()));
            reward.setReversalUserBalanceBefore(wallet.getBalance());
            reward.setReversalUserBalanceAfter(wallet.getBalance());
            reward.setReversalPlayerBalanceBefore(pb);
            reward.setReversalPlayerBalanceAfter(pw.getBalance());
            if (!playerWallets.updateById(pw)) throw new IllegalStateException("冲正扣回打手收益失败");
            transactions.record("REWARD_REVERSAL", "PLAYER", reward.getPlayerId(), reward.getIncome().negate(), pb, pw.getBalance(),
                    reward.getOrderId(), linked.getId(), null, "微信打赏冲正扣款 · " + reward.getRewardNo());
            paymentService.refundPlayerReward(linked.getId(), reward.getAmount(), "打赏冲正原路退款 · " + reward.getRewardNo());
            reward.setStatus("REVERSAL_REFUNDING");
            reward.setPendingRecovery(BigDecimal.ZERO);
        }
        if (!updateById(reward)) throw new IllegalStateException("打赏冲正记录未保存");
        audit.record("打赏冲正", id, before, Map.of("status", reward.getStatus(), "reason", reason, "pendingRecovery", reward.getPendingRecovery()));
        return reward;
    }
}
