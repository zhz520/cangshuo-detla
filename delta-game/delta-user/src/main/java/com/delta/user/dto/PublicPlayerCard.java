package com.delta.user.dto;

import java.math.BigDecimal;

@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
public record PublicPlayerCard(String playerId, String nickname, String avatar, boolean onlineStatus,
                               String levelName, BigDecimal avgRating) {}
