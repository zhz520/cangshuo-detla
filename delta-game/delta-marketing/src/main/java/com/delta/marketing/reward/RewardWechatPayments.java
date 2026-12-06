package com.delta.marketing.reward;

import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.event.BusinessEvent;
import com.delta.common.exception.BusinessException;
import com.delta.common.utils.Money;
import com.delta.order.entity.Order;
import com.delta.order.service.OrderService;
import com.delta.pay.config.WxPayConfiguration;
import com.delta.pay.entity.Payment;
import com.delta.pay.service.PaymentService;
import com.delta.pay.service.TransactionService;
import com.delta.pay.service.WechatOfficialPayService;
import com.delta.pay.service.WechatPayScene;
import com.delta.pay.service.impl.WxPayPrepayService;
import com.delta.player.entity.PlayerWallet;
import com.delta.player.service.PlayerWalletService;
import com.delta.system.service.RewardGrabRulesService;
import com.delta.system.service.SysConfigService;
import com.delta.user.entity.Wallet;
import com.delta.user.service.WalletService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static com.delta.marketing.reward.RewardService.normalizeRemark;

/** WeChat reward preparation and verified result handling. Callbacks use the caller's payment transaction. */
@RequiredArgsConstructor
@Slf4j
final class RewardWechatPayments {
    private static final String PREPAY_META_PREFIX = "reward:prepay:";
    private final RewardService rewards;
    private final OrderService orders;
    private final WalletService wallets;
    private final PlayerWalletService playerWallets;
    private final TransactionService transactions;
    private final RewardGrabRulesService rules;
    private final PaymentService paymentService;
    private final WxPayConfiguration wxPayConfiguration;
    private final WechatOfficialPayService officialPay;
    private final SysConfigService sysConfigs;
    private final StringRedisTemplate redis;

    boolean isReady() {
        if (wxPayConfiguration == null || !wxPayConfiguration.isEnabled() || wxPayConfiguration.getClients() == null) return false;
        boolean officialReady = officialPay != null && officialPay.runtime().ready();
        boolean h5Enabled = sysConfigs != null && "true".equalsIgnoreCase(sysConfigs.getConfigValue("wx.pay.h5-enabled", "false"));
        return officialReady || h5Enabled;
    }

    /** 发起微信公众号/扫码打赏支付（返回授权链接，支持微信内直付和微信外扫码轮询）。 */
    Map<String, String> prepareWechatOfficial(Long orderId, Long userId, BigDecimal amount, String requestId, String remark) {
        if (paymentService == null || wxPayConfiguration == null || officialPay == null
                || !wxPayConfiguration.isEnabled() || wxPayConfiguration.getClients() == null) {
            throw new BusinessException(400, "微信支付未启用，请选择余额打赏");
        }
        if (!officialPay.runtime().ready()) throw new BusinessException(400, "微信公众号支付尚未启用或配置不完整");
        validateWechatPrepay(orderId, userId, amount);
        Payment payment = paymentService.createPlayerRewardPayment(
                orderId, userId, amount, WechatPayScene.OFFICIAL_ACCOUNT, officialPay.runtime().appId());
        stashPrepayMeta(payment.getPaymentNo(), requestId, normalizeRemark(remark));
        String authorizeUrl = officialPay.authorizationUrl(
                payment.getPaymentNo(), userId, "PLAYER_REWARD", "/pages/order/detail?id=" + orderId);
        return Map.of("authorizeUrl", authorizeUrl, "paymentNo", payment.getPaymentNo());
    }

    /** 发起微信外 H5 打赏支付。 */
    Map<String, String> prepareWechatH5(Long orderId, Long userId, BigDecimal amount, String requestId, String remark, String clientIp) {
        if (sysConfigs == null || !"true".equalsIgnoreCase(sysConfigs.getConfigValue("wx.pay.h5-enabled", "false"))) {
            throw new BusinessException(403, "微信外 H5 支付已关闭");
        }
        var clients = wxPayConfiguration == null ? null : wxPayConfiguration.getClients();
        if (paymentService == null || wxPayConfiguration == null || !wxPayConfiguration.isEnabled() || clients == null) {
            throw new BusinessException(400, "微信支付未启用，请选择余额打赏");
        }
        validateWechatPrepay(orderId, userId, amount);
        Payment payment = paymentService.createPlayerRewardPayment(
                orderId, userId, amount, WechatPayScene.H5, clients.getConfig().appId());
        stashPrepayMeta(payment.getPaymentNo(), requestId, normalizeRemark(remark));
        try {
            var response = WxPayPrepayService.h5(clients, payment, "打手打赏", clientIp);
            return Map.of("h5Url", response.getH5Url(), "paymentNo", payment.getPaymentNo());
        } catch (Exception e) {
            log.error("打赏 H5 微信下单失败, orderId={}", orderId, e);
            throw new BusinessException(500, "发起微信打赏失败，请稍后重试");
        }
    }

    private void validateWechatPrepay(Long orderId, Long userId, BigDecimal amount) {
        Money.positive(amount);
        Order order = rewards.ownedOrder(orderId, userId, false);
        if (rewards.count(new LambdaQueryWrapper<Reward>().eq(Reward::getOrderId, orderId)) > 0)
            throw new BusinessException(409, "该订单已打赏，不可重复");
        var rule = rules.get();
        if (!rule.allowedPaymentMethods().contains("WECHAT")) {
            throw new BusinessException(400, "当前未开启微信打赏，请选择余额打赏");
        }
        String reason = rewards.unavailable(order, userId, rule);
        if (reason != null) throw new BusinessException(400, reason);
        if (amount.compareTo(rule.minAmount()) < 0 || amount.compareTo(rule.maxAmount()) > 0)
            throw new BusinessException(400, "打赏金额须在" + rule.minAmount() + "～" + rule.maxAmount() + "元之间");
        if (playerWallets.getByPlayerId(order.getPlayerId()) == null)
            throw new BusinessException("打手钱包不存在，请联系客服");
        reason = rewards.dailyLimit(userId, order.getPlayerId(), rule);
        if (reason != null) throw new BusinessException(400, reason);
    }

    private void stashPrepayMeta(String paymentNo, String requestId, String note) {
        if (redis == null || paymentNo == null) return;
        try {
            Map<String, String> meta = new HashMap<>();
            if (requestId != null) meta.put("requestId", requestId);
            if (note != null) meta.put("remark", note);
            redis.opsForValue().set(PREPAY_META_PREFIX + paymentNo, JSON.toJSONString(meta), Duration.ofHours(72));
        } catch (Exception ignored) {}
    }

    private Map<String, String> readPrepayMeta(String paymentNo) {
        if (redis == null || paymentNo == null) return Map.of();
        try {
            String raw = redis.opsForValue().get(PREPAY_META_PREFIX + paymentNo);
            if (raw == null || raw.isBlank()) return Map.of();
            var parsed = JSON.parseObject(raw);
            Map<String, String> out = new HashMap<>();
            if (parsed != null) {
                if (parsed.getString("requestId") != null) out.put("requestId", parsed.getString("requestId"));
                if (parsed.getString("remark") != null) out.put("remark", parsed.getString("remark"));
            }
            return out;
        } catch (Exception ignored) {
            return Map.of();
        }
    }

    /** 微信支付验签确认后在支付回调同一事务内入账打手钱包；重复或失效则返 false 由支付层自动原路退款。 */
    boolean onRewardPaid(Payment payment) {
        if (payment == null || payment.getOrderId() == null || payment.getUserId() == null) return false;
        Order order = orders.getOne(new LambdaQueryWrapper<Order>()
                .eq(Order::getId, payment.getOrderId())
                .eq(Order::getUserId, payment.getUserId())
                .last("FOR UPDATE"));
        if (order == null || order.getPlayerId() == null) return false;
        String rewardNo = rewardNoFor(payment.getPaymentNo());
        Reward existingByNo = rewards.getOne(new LambdaQueryWrapper<Reward>().eq(Reward::getRewardNo, rewardNo));
        if (existingByNo != null) return true;
        if (rewards.count(new LambdaQueryWrapper<Reward>().eq(Reward::getOrderId, payment.getOrderId())) > 0) return false;
        var rule = rules.get();
        if (rewards.unavailable(order, payment.getUserId(), rule) != null) return false;
        BigDecimal amount = payment.getAmount();
        if (!rule.allowedPaymentMethods().contains("WECHAT")
                || amount.compareTo(rule.minAmount()) < 0 || amount.compareTo(rule.maxAmount()) > 0) return false;
        Wallet wallet = wallets.getByUserId(payment.getUserId());
        PlayerWallet pw = playerWallets.getByPlayerId(order.getPlayerId());
        if (wallet == null || pw == null || rewards.dailyLimit(payment.getUserId(), order.getPlayerId(), rule) != null) return false;
        BigDecimal ub = wallet.getBalance();
        BigDecimal pb = pw.getBalance();
        BigDecimal fee = amount.multiply(rule.feePercent()).divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);
        BigDecimal income = amount.subtract(fee);

        Map<String, String> meta = readPrepayMeta(payment.getPaymentNo());
        String reqId = meta.getOrDefault("requestId", payment.getPaymentNo());
        if (rewards.count(new LambdaQueryWrapper<Reward>().eq(Reward::getUserId, payment.getUserId()).eq(Reward::getRequestId, reqId)) > 0) {
            reqId = payment.getPaymentNo();
        }

        Reward reward = new Reward();
        reward.setRewardNo(rewardNo);
        reward.setRequestId(reqId);
        reward.setUserId(payment.getUserId());
        reward.setPlayerId(order.getPlayerId());
        reward.setOrderId(order.getId());
        reward.setOrderNo(order.getOrderNo());
        reward.setAmount(amount);
        reward.setFeePercent(rule.feePercent());
        reward.setFee(fee);
        reward.setIncome(income);
        reward.setRemark(normalizeRemark(meta.get("remark")));
        reward.setPaymentMethod(payment.getPayMethod() == null || payment.getPayMethod().isBlank() ? "WECHAT" : payment.getPayMethod());
        reward.setStatus("PAID");
        reward.setPendingRecovery(BigDecimal.ZERO);
        reward.setUserBalanceBefore(ub);
        reward.setUserBalanceAfter(ub);
        reward.setPlayerBalanceBefore(pb);
        reward.setPlayerBalanceAfter(pb.add(income));
        reward.setCreatedAt(LocalDateTime.now());
        reward.setUpdatedAt(reward.getCreatedAt());

        pw.setBalance(pb.add(income));
        pw.setTotalIncome((pw.getTotalIncome() == null ? BigDecimal.ZERO : pw.getTotalIncome()).add(income));
        if (!playerWallets.updateById(pw) || !rewards.save(reward)) {
            throw new IllegalStateException("微信打赏入账失败");
        }
        transactions.record("REWARD_INCOME", "PLAYER", order.getPlayerId(), income, pb, pw.getBalance(),
                order.getId(), payment.getId(), null, "微信打赏收入 · " + order.getOrderNo() + " · " + rewardNo);
        rewards.notifyAfterCommit(new BusinessEvent(rewards, "打赏到账", "PLAYER", order.getPlayerId(), order.getId(), "收到打赏，实收¥" + income));
        return true;
    }

    void onRewardRefundSucceeded(Payment payment) {
        Reward reward = findRewardByPayment(payment);
        if (reward == null || !Set.of("REVERSAL_REFUNDING", "REVERSAL_REFUND_FAILED").contains(reward.getStatus())) return;
        reward.setStatus("REVERSED");
        reward.setPendingRecovery(BigDecimal.ZERO);
        reward.setReversedAt(LocalDateTime.now());
        reward.setUpdatedAt(reward.getReversedAt());
        if (!rewards.updateById(reward)) throw new IllegalStateException("打赏退款结果未保存");
        rewards.notifyAfterCommit(new BusinessEvent(rewards, "打赏冲正", "USER", reward.getUserId(), reward.getOrderId(), "异常打赏已原路退回微信"));
        rewards.notifyAfterCommit(new BusinessEvent(rewards, "打赏冲正", "PLAYER", reward.getPlayerId(), reward.getOrderId(), "异常打赏已冲正扣回"));
    }

    void onRewardRefundFailed(Payment payment) {
        Reward reward = findRewardByPayment(payment);
        if (reward == null || !"REVERSAL_REFUNDING".equals(reward.getStatus())) return;
        reward.setStatus("REVERSAL_REFUND_FAILED");
        reward.setUpdatedAt(LocalDateTime.now());
        if (!rewards.updateById(reward)) throw new IllegalStateException("打赏退款结果未保存");
    }

    private Reward findRewardByPayment(Payment payment) {
        if (payment == null || !"PLAYER_REWARD".equals(payment.getBizType()) || payment.getPaymentNo() == null
                || payment.getOrderId() == null || payment.getUserId() == null) return null;
        return rewards.getOne(new LambdaQueryWrapper<Reward>()
                .eq(Reward::getRewardNo, rewardNoFor(payment.getPaymentNo()))
                .eq(Reward::getOrderId, payment.getOrderId())
                .eq(Reward::getUserId, payment.getUserId())
                .eq(Reward::getPaymentMethod, payment.getPayMethod())
                .eq(Reward::getAmount, payment.getAmount())
                .last("FOR UPDATE"));
    }

    private static String rewardNoFor(String paymentNo) {
        String base = "RW" + (paymentNo == null ? "" : paymentNo);
        return base.length() > 40 ? base.substring(0, 40) : base;
    }

    Payment resolveRewardPayment(Reward reward) {
        String rn = reward.getRewardNo();
        if (rn == null || !rn.startsWith("RW") || rn.length() <= 2) return null;
        return paymentService.getOne(new LambdaQueryWrapper<Payment>()
                .eq(Payment::getPaymentNo, rn.substring(2))
                .eq(Payment::getBizType, "PLAYER_REWARD")
                .eq(Payment::getOrderId, reward.getOrderId())
                .eq(Payment::getUserId, reward.getUserId())
                .eq(Payment::getPayMethod, reward.getPaymentMethod())
                .eq(Payment::getAmount, reward.getAmount()));
    }
}
