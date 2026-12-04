package com.delta.order.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("order_progress")
public class OrderProgress {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long orderId;
    private String type;
    private String operatorType;
    private Long operatorId;
    // 仅状态变更记录填写前后状态；服务进度和完工凭证可以单独写入，不用伪造状态迁移。
    private String fromStatus;
    private String toStatus;
    private String content;
    private String images;
    private String remark;
    private LocalDateTime createdAt;
}
