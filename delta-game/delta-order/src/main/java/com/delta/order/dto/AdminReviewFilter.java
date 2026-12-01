package com.delta.order.dto;

import java.time.LocalDateTime;

public record AdminReviewFilter(Long productId, Long playerId, Integer rating, Boolean anonymous,
                                String keyword, LocalDateTime startTime, LocalDateTime endTime) {}
