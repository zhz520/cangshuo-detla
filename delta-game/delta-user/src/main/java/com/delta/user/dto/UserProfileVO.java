package com.delta.user.dto;

import lombok.Data;

@Data
public class UserProfileVO {
    private Long id;
    private String nickname;
    private String avatar;
    private String bio;
    private boolean publicShowReviews;
    private boolean publicShowFollows;
    @com.fasterxml.jackson.databind.annotation.JsonSerialize(using=com.delta.common.security.utils.MaskedPhoneSerializer.class)
    private String phone;
    private java.math.BigDecimal balance;
    private Integer unreadMessageCount;
    private UserProfileReviewVO profileReview;

    /** Use a decimal string for identity checks in clients without 64-bit JSON integers. */
    public String getUid() {
        return id == null ? null : id.toString();
    }
}
