package com.delta.order.dto;

import com.delta.common.membership.CustomerMembership.PublicBadge;
import lombok.Data;

import java.time.LocalDateTime;

@Data
public class ReviewView {
    private Long id;
    private Long orderId;
    private Long userId;
    private Long playerId;
    private Long productId;
    private String playerName;
    private Integer rating;
    private String content;
    private String images;
    private LocalDateTime createdAt;
    private String displayNickname;
    private String userNickname;
    private String userAvatar;
    private String productName;
    private Boolean anonymous;
    private PublicBadge customerMembership;
}
