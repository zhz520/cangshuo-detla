package com.delta.system.service;

import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.exception.BusinessException;
import com.delta.system.entity.SysConfig;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class RewardGrabRulesService {
    public static final String KEY = "features.reward_grab";
    public static final Set<String> SUPPORTED_PAYMENT_METHODS = Set.of("BALANCE", "WECHAT");
    private final SysConfigService configs;
    public record Rules(@NotNull Boolean rewardEnabled,
            @NotNull @DecimalMin("0.01") @DecimalMax("10000") @Digits(integer=5,fraction=2) BigDecimal minAmount,
            @NotNull @DecimalMin("0.01") @DecimalMax("10000") @Digits(integer=5,fraction=2) BigDecimal maxAmount,
            @NotNull @Min(1) @Max(365) Integer validDays,
            @NotNull @Min(1) @Max(1000) Integer userDailyLimit,
            @NotNull @Min(1) @Max(1000) Integer playerDailyLimit,
            @NotNull @Min(1) @Max(1000) Integer pairDailyLimit,
            @NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer=3,fraction=2) BigDecimal feePercent,
            @NotNull @Min(30) @Max(600) Integer captchaSeconds,
            @NotNull @Min(1) @Max(10) Integer captchaAttempts,
            @NotNull @Min(3) @Max(120) Integer captchaRefreshSeconds,
            List<String> paymentMethods) {
        public Rules(Boolean rewardEnabled, BigDecimal minAmount, BigDecimal maxAmount, Integer validDays,
                     Integer userDailyLimit, Integer playerDailyLimit, Integer pairDailyLimit, BigDecimal feePercent,
                     Integer captchaSeconds, Integer captchaAttempts, Integer captchaRefreshSeconds) {
            this(rewardEnabled, minAmount, maxAmount, validDays, userDailyLimit, playerDailyLimit, pairDailyLimit,
                    feePercent, captchaSeconds, captchaAttempts, captchaRefreshSeconds, List.of("BALANCE"));
        }

        public List<String> allowedPaymentMethods() {
            if (paymentMethods == null || paymentMethods.isEmpty()) return List.of("BALANCE");
            LinkedHashSet<String> clean = new LinkedHashSet<>();
            for (String item : paymentMethods) {
                if (item == null || item.isBlank()) continue;
                String normalized = item.trim().toUpperCase(Locale.ROOT);
                if (SUPPORTED_PAYMENT_METHODS.contains(normalized)) clean.add(normalized);
            }
            return clean.isEmpty() ? List.of("BALANCE") : new ArrayList<>(clean);
        }
    }
    public Rules get() {
        // Read the committed database value; avoid stale cache repopulation during admin transactions.
        SysConfig row=configs.getOne(new LambdaQueryWrapper<SysConfig>().eq(SysConfig::getConfigKey,KEY));
        String value = row==null ? "" : row.getConfigValue();
        if (value.isBlank()) return defaults();
        Rules parsed = JSON.parseObject(value, Rules.class);
        if (parsed == null) return defaults();
        return new Rules(parsed.rewardEnabled(), parsed.minAmount(), parsed.maxAmount(), parsed.validDays(),
                parsed.userDailyLimit(), parsed.playerDailyLimit(), parsed.pairDailyLimit(), parsed.feePercent(),
                parsed.captchaSeconds(), parsed.captchaAttempts(), parsed.captchaRefreshSeconds(),
                parsed.allowedPaymentMethods());
    }
    public static Rules defaults() {
        return new Rules(false,new BigDecimal("1"),new BigDecimal("200"),30,10,5,5,
                BigDecimal.ZERO,120,5,10,List.of("BALANCE"));
    }
    /** 打赏金额上下限、支付方式和抢单验证参数作为一组规则保存，不允许最低金额大于最高金额。 */
    @Transactional(rollbackFor=Exception.class)
    public void save(Rules rules) {
        if(rules.minAmount().compareTo(rules.maxAmount())>0) throw new BusinessException(400,"最低金额不能高于最高金额");
        LinkedHashSet<String> methods = new LinkedHashSet<>();
        if (rules.paymentMethods() != null) {
            for (String raw : rules.paymentMethods()) {
                if (raw == null || raw.isBlank()) continue;
                String key = raw.trim().toUpperCase(Locale.ROOT);
                if (!SUPPORTED_PAYMENT_METHODS.contains(key)) throw new BusinessException(400, "不支持的打赏支付方式: " + raw);
                methods.add(key);
            }
        }
        if (methods.isEmpty()) {
            if (Boolean.TRUE.equals(rules.rewardEnabled()) && rules.paymentMethods() != null) {
                throw new BusinessException(400, "请至少选择一种打赏支付方式");
            }
            methods.add("BALANCE");
        }
        Rules normalized = new Rules(rules.rewardEnabled(), rules.minAmount(), rules.maxAmount(), rules.validDays(),
                rules.userDailyLimit(), rules.playerDailyLimit(), rules.pairDailyLimit(), rules.feePercent(),
                rules.captchaSeconds(), rules.captchaAttempts(), rules.captchaRefreshSeconds(), new ArrayList<>(methods));
        SysConfig row=configs.getOne(new LambdaQueryWrapper<SysConfig>().eq(SysConfig::getConfigKey,KEY));
        if(row==null) {
            row=new SysConfig();
            row.setConfigKey(KEY);
            row.setConfigName("打赏与抢单验证规则");
            row.setValueType("json");
            row.setConfigGroup("reward-grab");
            row.setRemark("在打赏与抢单设置页面修改");
            row.setCreatedAt(LocalDateTime.now());
            row.setUpdatedAt(row.getCreatedAt());
        }
        row.setConfigValue(JSON.toJSONString(normalized));
        if(row.getId()==null) configs.save(row);
        else configs.updateById(row);
    }
}
