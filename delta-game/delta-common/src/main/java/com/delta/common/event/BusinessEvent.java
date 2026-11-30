package com.delta.common.event;

import lombok.Getter;
import org.springframework.context.ApplicationEvent;
import java.time.Instant;

/**
 * 通用业务事件，用于触发异步通知
 */
@Getter
public class BusinessEvent extends ApplicationEvent {
    public record Approval(String operator, Instant approvedAt) {}
    private final String eventType;
    private final String userType;
    private final Long userId;
    private final Long orderId;
    private final String message;
    private final Approval approval;
    /** Immutable publisher identity. With no orderId it belongs to the separate deposit workflow. */
    private final Long refundRequestId;

    public BusinessEvent(Object source, String eventType, String userType, Long userId, Long orderId, String message) {
        this(source, eventType, userType, userId, orderId, message, null);
    }

    public BusinessEvent(Object source, String eventType, String userType, Long userId, Long orderId, String message, Approval approval) {
        this(source,eventType,userType,userId,orderId,message,approval,null);
    }

    public static BusinessEvent refund(Object source, String eventType, String userType, Long userId,
                                       Long orderId, String message, long refundRequestId) {
        if (refundRequestId <= 0) throw new IllegalArgumentException("Missing refund request ID");
        return new BusinessEvent(source,eventType,userType,userId,orderId,message,null,refundRequestId);
    }

    private BusinessEvent(Object source, String eventType, String userType, Long userId, Long orderId,
                          String message, Approval approval, Long refundRequestId) {
        super(source);
        this.eventType = eventType;
        this.userType = userType;
        this.userId = userId;
        this.orderId = orderId;
        this.message = message;
        this.approval = approval;
        this.refundRequestId = refundRequestId;
    }
}
