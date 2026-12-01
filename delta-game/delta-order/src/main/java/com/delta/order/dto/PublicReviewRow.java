package com.delta.order.dto;

import java.time.LocalDateTime;

/** Internal row; author columns are null unless the review can name its author. */
public record PublicReviewRow(Long id, Integer rating, String content, String images, LocalDateTime createdAt,
                              Long publicUserId, String userNickname, String userAvatar, String productName) {}
