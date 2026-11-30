package com.delta.pay.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.IService;
import com.delta.common.exception.BusinessException;
import com.delta.order.service.OrderService;
import com.delta.pay.entity.Payment;
import com.delta.pay.service.WechatPayScene;
import com.delta.system.service.SysConfigService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Account/deposit rules and the established owner-before-payment lock order. */
@Slf4j
@Service
@RequiredArgsConstructor
class PaymentAccounts {
    private final JdbcTemplate jdbc;
    private final SysConfigService sysConfigService;
    private final OrderService orderService;

    BigDecimal playerDepositRequiredAmount(Long userId) {
        BigDecimal override = jdbc.query(
                "SELECT p.deposit_override_amount FROM `user` u JOIN player p ON p.openid=u.openid AND p.deleted=0 " +
                        "WHERE u.id=? AND u.deleted=0 LIMIT 1",
                rs -> rs.next() ? rs.getBigDecimal(1) : null, userId);
        if (override != null) return override.setScale(2, RoundingMode.HALF_UP);
        String mode=sysConfigService.getConfigValue("player.deposit_mode",
                "true".equalsIgnoreCase(sysConfigService.getConfigValue("player.deposit_required","true"))?"REQUIRED":"NONE").trim().toUpperCase();
        if("NONE".equals(mode))return BigDecimal.ZERO;
        if("REQUIRED".equals(mode))return getPlayerDepositAmount();
        if("BEFORE_WITHDRAW".equals(mode)) {
            var rows=jdbc.queryForList("SELECT COALESCE(l.withdraw_deposit_amount,0) AS amount FROM `user` u JOIN player p ON p.openid=u.openid AND p.deleted=0 LEFT JOIN player_level l ON l.id=p.level AND l.deleted=0 WHERE u.id=? AND u.deleted=0 LIMIT 1",userId);
            return rows.isEmpty()?BigDecimal.ZERO:new BigDecimal(String.valueOf(rows.get(0).get("amount")));
        }
        return getPlayerDepositAmount();
    }

    BigDecimal playerDepositPaidAmount(Long userId) {
        BigDecimal value=jdbc.queryForObject("SELECT COALESCE(SUM(amount),0) FROM payment WHERE user_id=? AND biz_type='PLAYER_DEPOSIT' AND status='PAID'",BigDecimal.class,userId);
        return value==null?BigDecimal.ZERO:value;
    }

    String latestPaidPlayerDepositNo(Long userId) {
        var rows = jdbc.queryForList("SELECT payment_no FROM payment WHERE user_id=? AND biz_type='PLAYER_DEPOSIT' " +
                "AND status='PAID' ORDER BY paid_at DESC,id DESC LIMIT 1", String.class, userId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    boolean verifyPlayerDepositPayment(IService<Payment> payments, String paymentNo, Long userId) {
        if (paymentNo == null || paymentNo.isBlank()) return false;
        BigDecimal expectedAmount = playerDepositRequiredAmount(userId);
        Payment payment = payments.getOne(new LambdaQueryWrapper<Payment>()
                .eq(Payment::getPaymentNo, paymentNo));
        if (payment == null) return false;
        if (!"PLAYER_DEPOSIT".equals(payment.getBizType())) return false;
        if (!"PAID".equals(payment.getStatus())) return false;
        if (!userId.equals(payment.getUserId())) return false;
        // Deposit creation charges only the outstanding amount, so a top-up receipt
        // need not equal the entire current requirement.
        return playerDepositPaidAmount(userId).compareTo(expectedAmount) >= 0;
    }

    boolean isGuestUser(Long userId) {
        Integer guestCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM `user` WHERE id=? AND deleted=0 AND status=1 AND is_guest=1",
                Integer.class, userId);
        return guestCount != null && guestCount > 0;
    }

    Payment lockPayment(IService<Payment> payments, Long id) {
        Payment candidate=payments.getById(id);
        if(candidate==null) throw new BusinessException("支付记录不存在");
        return lockOwnerThenPayment(payments, candidate, id);
    }

    // OrderService.getById takes the order row lock when the facade transaction is active.
    Payment lockOwnerThenPayment(IService<Payment> payments, Payment candidate, Long id) {
        if (candidate.getOrderId() != null) orderService.getById(candidate.getOrderId());
        else lockUser(candidate.getUserId());
        return payments.getOne(new LambdaQueryWrapper<Payment>().eq(Payment::getId, id).last("FOR UPDATE"));
    }

    void lockUser(Long userId) {
        if(jdbc.queryForList("SELECT id FROM `user` WHERE id=? AND deleted=0 FOR UPDATE",userId).isEmpty())
            throw new BusinessException("用户不存在");
    }

    static boolean isWechatPayment(Payment payment) {
        return "WECHAT".equals(payment.getPayMethod())
                || java.util.Set.of(WechatPayScene.MINIAPP.payMethod(),WechatPayScene.OFFICIAL_ACCOUNT.payMethod(),
                        WechatPayScene.H5.payMethod()).contains(payment.getPayMethod());
    }

    private BigDecimal getPlayerDepositAmount() {
        String amountStr = sysConfigService.getConfigValue("player.deposit_amount", "100");
        try {
            return new BigDecimal(amountStr);
        } catch (Exception e) {
            log.warn("打手押金金额配置无效，使用默认值100");
            return new BigDecimal("100");
        }
    }
}
