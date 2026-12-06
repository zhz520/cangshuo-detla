package com.delta.user.dto;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class UserProfileReviewVO {
    private Long id;
    private Long userId;
    private String phone;
    private String currentNickname;
    private String currentAvatar;
    private String requestedNickname;
    private String requestedAvatar;
    private String status;
    private Long reviewerId;
    private String reviewerRole;
    private String reviewerName;
    private String reviewNote;
    private LocalDateTime createdAt;
    private LocalDateTime reviewedAt;
}
