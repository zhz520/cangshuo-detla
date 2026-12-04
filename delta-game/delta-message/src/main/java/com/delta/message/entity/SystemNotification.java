package com.delta.message.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

// 站内通知按收件人角色和编号归属；客服广播共用一条通知，个人已读另存回执。
@Data
@TableName("system_notification")
public class SystemNotification {
    /** 前端兼容：列表/详情用 type 表示 bizType */
    public String getType() { return getBizType(); }
    @TableId(type = IdType.AUTO)
    private Long id;
    private String receiverType;
    private Long receiverId;
    private String title;
    private String content;
    private String bizType;
    private Long relatedId;
    private Integer isRead;
    private LocalDateTime createdAt;
}
