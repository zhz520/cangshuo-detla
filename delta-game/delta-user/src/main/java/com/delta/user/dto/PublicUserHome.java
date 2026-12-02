package com.delta.user.dto;

import com.delta.common.membership.CustomerMembership.PublicBadge;
import com.fasterxml.jackson.annotation.JsonInclude;

/** The complete response allowlist for an unauthenticated profile read. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record PublicUserHome(String id, String nickname, String avatar, PublicBadge membership,
                             String playerId, boolean verifiedPlayer, long reviewCount, String joinedAt,
                             String bio, long companionDays, long followingCount, boolean showReviews,
                             boolean showFollows, PublicPlayerCard playerCard) {}
