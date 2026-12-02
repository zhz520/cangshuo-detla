package com.delta.user.dto;

import java.util.List;

@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
public record PublicUserReview(String id, int rating, String content, List<String> images, String createdAt,
                               String productId, String productName, String playerId, String playerNickname) {}
