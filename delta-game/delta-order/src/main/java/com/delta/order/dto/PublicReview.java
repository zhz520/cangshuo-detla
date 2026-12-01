package com.delta.order.dto;

import com.delta.common.membership.CustomerMembership.PublicBadge;
import com.fasterxml.jackson.annotation.JsonInclude;

/** Public projection. An anonymous row has no author identifier or badge; its avatar is site branding. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PublicReview(String id, Integer rating, String content, String images, String createdAt,
                           boolean anonymous, String userId, String userNickname, String userAvatar,
                           PublicBadge customerMembership, String productName) {}
