package com.delta.system.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

import java.math.BigDecimal;

/** 余额充值套餐：amount 为实际支付金额，bonus 为额外赠送余额，支持 10 种内置档位特效与安全自定义样式代码。 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
public class RechargePackage {
    private String id;
    private String name;
    private BigDecimal amount;
    private BigDecimal bonus;
    private Boolean enabled;
    private Integer sort;
    private String effectPreset;
    private String badgeText;
    private String subtitle;
    private String customCss;
}
