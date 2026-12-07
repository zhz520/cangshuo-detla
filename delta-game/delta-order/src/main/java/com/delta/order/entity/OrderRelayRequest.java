package com.delta.order.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("order_relay_request")
public class OrderRelayRequest {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long orderId;
    // 接力单分别记录原打手及分成、审核结果和接手打手；与客户发起的换人申请分开存储。
    private Long originalPlayerId;
    private String splitType;
    private BigDecimal splitAmount;
    private String reason;
    private String status;
    private Long newPlayerId;
    private Long reviewedBy;
    private LocalDateTime reviewedAt;
    private String rejectReason;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    @TableField(exist = false)
    private String orderNo;
    @TableField(exist = false)
    private String productName;
    @TableField(exist = false)
    private BigDecimal orderAmount;
    @TableField(exist = false)
    private String originalPlayerName;
    @TableField(exist = false)
    private String newPlayerName;
    @TableField(exist = false)
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private Boolean approvalAvailable;
}
