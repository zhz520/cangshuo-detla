package com.delta.order.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/** Staff writes a full review representation. A null userId means no linked customer. */
public record AdminReviewWriteRequest(
        @NotNull @Positive Long productId,
        @NotNull @Positive Long playerId,
        @Positive Long userId,
        @Size(max = 100) String displayNickname,
        @NotNull @Min(1) @Max(5) Integer rating,
        @NotBlank @Size(max = 500) String content,
        @Size(max = 4096) String images,
        Boolean anonymous,
        LocalDateTime createdAt) {}
