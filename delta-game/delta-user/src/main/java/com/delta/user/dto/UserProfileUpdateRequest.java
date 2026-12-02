package com.delta.user.dto;

public record UserProfileUpdateRequest(String nickname, String avatar, String bio,
                                       Boolean publicShowReviews, Boolean publicShowFollows) {}
