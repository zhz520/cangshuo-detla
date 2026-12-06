package com.delta.pay.controller;

import com.delta.common.domain.R;
import com.delta.common.security.service.RateLimitService;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.pay.entity.Payment;
import com.delta.pay.service.PaymentService;
import jakarta.servlet.http.HttpServletResponse;
import java.math.BigDecimal;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/pay/batch")
@RequiredArgsConstructor
public class BatchPaymentController {
    private final PaymentService paymentService;
    private final RateLimitService limits;

    /** 跨商品合并结算批次余额一键支付：单事务原子扣款并逐单入账，保持财务对账一致。 */
    @PostMapping("/{batchNo}/balance")
    public R<Map<String, Object>> batchBalancePay(@PathVariable String batchNo, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store, private");
        Long userId = SecurityUtils.getUserId();
        limits.check("pay-batch-balance:" + userId, 10, 60);
        var payments = paymentService.createBatchBalancePayment(batchNo, userId);
        BigDecimal total = payments.stream().map(Payment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return R.ok(Map.of("batchNo", batchNo, "paidCount", payments.size(), "totalAmount", total));
    }
}
