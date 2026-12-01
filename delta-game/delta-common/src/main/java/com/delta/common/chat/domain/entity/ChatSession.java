package com.delta.common.chat.domain.entity;

import com.baomidou.mybatisplus.annotation.*;
import com.delta.common.domain.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.time.LocalDateTime;

/**
 * 私聊会话：仅 id1/id2 两个参与者，id1 < id2
 * 编码规则见 ChatParticipantId
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("chat_session")
public class ChatSession extends BaseEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    @TableField(exist = false)
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private com.delta.common.membership.CustomerMembershipBadge customerMembership;
    @TableField(exist = false)
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private String targetUserId;
    private Long id1;        // 参与者1编码ID(较小)
    private Long id2;        // 参与者2编码ID(较大)
    private String status;   // ACTIVE/CLOSED
    private LocalDateTime lastMessageAt;
    private Long transferVersion;
    private Integer rating;
    private String ratingComment;
    private LocalDateTime ratedAt;

    /** 对方编码ID（非DB字段，列表展示用） */
    @TableField(exist = false)
    private Long targetId;
    /** 对方昵称（非DB字段） */
    @TableField(exist = false)
    private String targetName;
    /** 对方头像（非DB字段） */
    @TableField(exist = false)
    private String avatar;
    /** 最后一条消息内容（非DB字段） */
    @TableField(exist = false)
    private String lastMessage;
    /** 未读消息数（非DB字段） */
    @TableField(exist = false)
    private Integer unreadCount;
    /** 对方身份 USER/PLAYER/CS（非DB字段） */
    @TableField(exist = false)
    private String targetType;
}
