package com.delta.pay.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.IService;
import com.delta.common.enums.OrderStatusEnum;
import com.delta.common.event.BusinessEvent;
import com.delta.common.exception.BusinessException;
import com.delta.common.tenant.TenantKeyEncoder;
import com.delta.common.utils.IdGenerator;
import com.delta.order.entity.Order;
import com.delta.order.service.OrderProgressService;
import com.delta.order.service.OrderService;
import com.delta.pay.entity.Payment;
import com.delta.pay.service.TransactionService;
import com.delta.pay.service.WechatPayScene;
import com.delta.product.entity.Product;
import com.delta.product.service.ProductService;
import com.delta.user.entity.Wallet;
import com.delta.user.service.WalletService;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/** Balance payment and order progress, sales and timeout effects shared with verified channel posting. */
@Slf4j
@Service
@RequiredArgsConstructor
class OrderPaymentPosting {
    private final TransactionService transactionService;
    private final OrderService orderService;
    private final OrderProgressService orderProgressService;
    private final WalletService walletService;
    private final ProductService productService;
    private final StringRedisTemplate redisTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final PaymentAccounts accounts;
    @Autowired(required = false) private TenantKeyEncoder tenantKeys;

    Payment createBalancePayment(IService<Payment> payments, Long orderId, Long userId) {
        Order order = orderService.getById(orderId);
        if (order == null || !userId.equals(order.getUserId())) throw new BusinessException(404, "订单不存在");
        if (accounts.isGuestUser(userId))
            throw new BusinessException(403, "游客订单仅支持在线微信支付");
        if (!OrderStatusEnum.PENDING_PAYMENT.name().equals(order.getStatus()))
            throw new BusinessException("订单状态不允许支付");
        if (order.getPayDeadline() != null && order.getPayDeadline().isBefore(LocalDateTime.now()))
            throw new BusinessException("订单已超时，请重新下单");

        com.delta.common.utils.Money.positive(order.getAmount());
        if(payments.count(new LambdaQueryWrapper<Payment>().eq(Payment::getOrderId,orderId).eq(Payment::getStatus,"PAYING")
                .in(Payment::getPayMethod,"WECHAT",WechatPayScene.MINIAPP.payMethod(),
                        WechatPayScene.OFFICIAL_ACCOUNT.payMethod(),WechatPayScene.H5.payMethod()))>0)
            throw new BusinessException(409,"订单已发起微信支付，请关闭该笔微信支付后再使用余额");
        return doBalancePay(payments, orderId, userId, order);
    }

    private Payment doBalancePay(IService<Payment> payments, Long orderId, Long userId, Order order) {
        Wallet wallet = walletService.getByUserId(userId);
        if (wallet == null) throw new BusinessException("钱包不存在");
        BigDecimal available = wallet.getBalance().subtract(wallet.getFrozenAmount());
        if (available.compareTo(order.getAmount()) < 0) {
            throw new BusinessException("余额不足");
        }

        BigDecimal balanceBefore = wallet.getBalance();
        wallet.setBalance(wallet.getBalance().subtract(order.getAmount()));
        walletService.updateById(wallet);

        Payment payment = new Payment();
        payment.setPaymentNo(IdGenerator.nextPaymentNo());
        payment.setOrderId(orderId);
        payment.setUserId(userId);
        payment.setBizType("ORDER");
        payment.setAmount(order.getAmount());
        payment.setPayMethod("BALANCE");
        payment.setStatus("PAID");
        payment.setPaidAt(LocalDateTime.now());
        payments.save(payment);

        transactionService.record("CONSUMPTION", "USER", userId, order.getAmount().negate(),
                balanceBefore, wallet.getBalance(), orderId, payment.getId(), null, "余额支付");

        String fromStatus = order.getStatus();
        order.setStatus(OrderStatusEnum.PAID.name());
        order.setUpdatedAt(LocalDateTime.now());
        orderService.updateById(order);
        recordProgress(orderId, fromStatus, OrderStatusEnum.PAID.name(), "USER", userId, "余额支付成功");

        incrementSalesCount(order.getProductId());

        // 支付成功，删除Redis超时取消key
        deleteTimeout(orderId);

        eventPublisher.publishEvent(new BusinessEvent(payments, "ORDER_PAID",
                "USER", userId, orderId, "订单支付成功，等待打手接单"));

        // 若下单时指定了打手，支付成功后自动指派
        if (order.getDesignatedPlayerId() != null) {
            try {
                orderService.assignOrder(orderId, order.getDesignatedPlayerId());
            } catch (Exception e) {
                log.warn("支付成功后自动指派失败 orderId={} playerId={}", orderId, order.getDesignatedPlayerId(), e);
            }
        }

        return payment;
    }

    void incrementSalesCount(Long productId) {
        if (productId == null) return;
        Product product = productService.getById(productId);
        if (product != null) {
            product.setSalesCount((product.getSalesCount() == null ? 0 : product.getSalesCount()) + 1);
            productService.updateById(product);
        }
    }

    void recordProgress(Long orderId, String from, String to, String operatorType, Long operatorId, String content) {
        com.delta.order.entity.OrderProgress progress = new com.delta.order.entity.OrderProgress();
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

    private String namespaced(String key) { return tenantKeys == null ? key : tenantKeys.key(key); }

    void deleteTimeout(Long orderId) {
        redisTemplate.delete(namespaced("order:pay_timeout:" + orderId));
    }
}
