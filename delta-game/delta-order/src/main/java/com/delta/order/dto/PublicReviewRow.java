package com.delta.order.dto;

import java.time.LocalDateTime;

/** The public query never loads the account metadata of anonymous authors. */
public record PublicReviewRow(Long id, Integer rating, String content, String images, LocalDateTime createdAt,
                              Integer anonymous, Long publicUserId, String userNickname, String userAvatar,
                              String productName) {}
