package com.delta.admin.service;

import com.delta.common.exception.BusinessException;
import com.delta.pay.service.TransactionService;
import com.delta.user.entity.Wallet;
import com.delta.user.service.WalletService;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.Map;
import org.springframework.stereotype.Service;

/** The wallet read (FOR UPDATE), balance change and matching ledger entry share one transaction. */
@Service
@RequiredArgsConstructor
public class AdminBalanceAdjustmentService {
    private final WalletService walletService;

    @Transactional(rollbackFor = Exception.class)
    public void adjust(Long id, Map<String, Object> body, TransactionService transactionService) {
        if (body == null || body.get("amount") == null) throw new BusinessException(400,"请输入调整金额");
        BigDecimal amount;
        try { amount = new BigDecimal(body.get("amount").toString()); }
        catch (NumberFormatException error) { throw new BusinessException(400,"调整金额格式不正确"); }
        com.delta.common.utils.Money.positive(amount.abs());
        String remark = Objects.toString(body.get("remark"), "").trim();
        if (remark.length() > 200) throw new BusinessException(400,"调整备注不能超过200字");
        if (amount.compareTo(BigDecimal.ZERO) == 0) {
            throw new BusinessException("调整金额不能为0");
        }

        Wallet wallet = walletService.getByUserId(id);
        if (wallet == null) {
            walletService.initWallet(id);
            wallet = walletService.getByUserId(id);
        }

        BigDecimal balanceBefore = wallet.getBalance();
        BigDecimal balanceAfter = balanceBefore.add(amount);
        if (balanceAfter.compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException("调整后余额不能为负数");
        }

        wallet.setBalance(balanceAfter);
        walletService.updateById(wallet);

        String type = amount.compareTo(BigDecimal.ZERO) > 0 ? "ADMIN_RECHARGE" : "ADMIN_DEDUCT";
        transactionService.record(type, "USER", id, amount.abs(),
                balanceBefore, balanceAfter, null, null, null,
                "管理员调整: " + (remark.isEmpty() ? (amount.compareTo(BigDecimal.ZERO) > 0 ? "充值" : "扣款") : remark));
    }
}
