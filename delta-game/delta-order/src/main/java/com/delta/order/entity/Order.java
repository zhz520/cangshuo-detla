package com.delta.order.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Data
@TableName("`order`")
public class Order {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String orderNo;
    private String orderSource;
    // Administrative visibility only. Never apply a global logic-delete filter to financial history.
    @TableField(value = "deleted", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    @com.fasterxml.jackson.annotation.JsonIgnore
    private Integer archived;
    private Long userId;
    @TableField(exist = false)
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String publicBuyerId;
    @com.baomidou.mybatisplus.annotation.TableField(exist = false)
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private String playerUserId;

    @com.fasterxml.jackson.annotation.JsonGetter("userId")
    public Object userIdForView() {
        return publicBuyerId != null ? publicBuyerId : userId;
    }
    @TableField(exist = false)
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private com.delta.common.membership.CustomerMembershipBadge customerMembership;
    private Long productId;
    private Integer quantity;
    private String noticeRevision;
    private String productName;
    private String specInfo;

    @com.fasterxml.jackson.annotation.JsonGetter("specInfo")
    public String specInfoForDisplay(){
        if(specInfo!=null && specInfo.startsWith("\"")){
            try { return com.alibaba.fastjson2.JSON.parseObject(specInfo,String.class); }
            catch(RuntimeException ignored){ /* Existing unstructured order note. */ }
        }
        return specInfo;
    }
    private BigDecimal amount;
    private BigDecimal baseAmount;
    private BigDecimal priceIncreaseRate;
    private BigDecimal priceIncreaseAmount;
    private String memberTier;
    private BigDecimal memberDiscountRate;
    private BigDecimal memberDiscountAmount;
    private Long couponId;
    private String couponName;
    private BigDecimal couponDiscountAmount;
    private Integer requestedPlayerLevelId;
    private String playerLevelName;
    /** 下单时快照的抽佣比例（0~1，如 0.1 表示 10%），来自 sys_config settlement.commission_rate */
    private BigDecimal commissionRate;
    private String gameAccount;
    private String contact;
    private String remark;
    private String extraFields;
    private Integer requiredPlayerCount;
    private Long designatedPlayerId;
    private Long playerId;
    /** 归属客服；为空表示公共池。通过兼容查询填充，避免旧库与测试夹具依赖新列。 */
    @TableField(exist = false)
    private Long csId;
    /** 下单时快照的附加服务 JSON。通过兼容查询填充。 */
    @TableField(exist = false)
    private String addonInfo;
    /** 附加服务加价总额。通过兼容查询填充。 */
    @TableField(exist = false)
    private BigDecimal addonAmount;
    /** 买家期望开黑/预约时段。通过兼容查询填充。 */
    @TableField(exist = false)
    private String preferredTime;
    /** 合并结算批次号。通过兼容查询填充。 */
    @TableField(exist = false)
    private String batchNo;
    private String status;
    private LocalDateTime payDeadline;
    private LocalDateTime assignTime;
    private LocalDateTime acceptTime;
    private LocalDateTime teammateDeadline;
    private LocalDateTime startTime;
    private LocalDateTime completeTime;
    private LocalDateTime confirmTime;
    private LocalDateTime autoConfirmDeadline;
    private Integer settled;
    private BigDecimal settleAmount;
    private LocalDateTime settleTime;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    /** 打手昵称（非DB字段，列表展示用） */
    @TableField(exist = false)
    private String playerName;
    /** Computed by staff queries only; never a persisted or writable order field. */
    @TableField(exist = false)
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private String exceptionCodes;
    @TableField(exist = false)
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private String staffActionBlocks;
    /** 打手头像（非DB字段，列表展示用） */
    @TableField(exist = false)
    private String playerAvatar;
    /** 用户昵称（非DB字段，打手端展示用） */
    @TableField(exist = false)
    private String userNickname;
    /** 用户头像（非DB字段，打手端展示用） */
    @TableField(exist = false)
    private String userAvatar;
    /** 下单客户完整手机号，仅由 ADMIN/CS 订单接口填充。 */
    @TableField(exist = false)
    private String userPhone;
    /** 归属客服昵称（非DB字段）。 */
    @TableField(exist = false)
    private String csName;
    /** 队友列表（非DB字段，详情展示用） */
    @TableField(exist = false)
    private List<OrderPlayer> teammates;
}
