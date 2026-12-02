package com.delta.marketing.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.LocalDateTime;
import java.util.List;
import jakarta.validation.constraints.*;

public final class GrabRiskDto {
    private GrabRiskDto() {}

    public enum Mode { OBSERVE }
    public enum Status { OPEN, DISMISSED, CONFIRMED }
    public enum Decision { CONFIRMED, DISMISSED }
    public enum EventType { CAPTCHA_REJECTED, VERIFY_RATE_LIMITED, CHALLENGE_REJECTED, CHALLENGE_RATE_LIMITED }

    public record GrabRiskReasonCount(EventType reason, long count) {}
    public record GrabRiskOverview(long totalEvents, long openEvents, long whitelistedEvents, long activeWhitelist,
                           List<GrabRiskReasonCount> byReason) {}
    public record GrabRiskPage<T>(List<T> records, long total, int page, int size) {}
    public record GrabRiskEvent(long id, long playerId, long orderId, Mode mode, EventType eventType, LocalDateTime occurredAt,
                        Status status, boolean whitelistHit, Long reviewedBy, LocalDateTime reviewedAt, String note) {}
    public record GrabRiskWhitelist(long id, long playerId, LocalDateTime expiresAt, String reason, boolean active,
                            long createdBy, Long revokedBy, LocalDateTime revokedAt) {}
    public record GrabRiskReview(@NotNull Decision status, @NotBlank @Size(max=240) String note) {}
    public record GrabRiskCreate(@NotNull @Positive Long playerId, @NotNull @JsonFormat(pattern="yyyy-MM-dd'T'HH:mm:ss") LocalDateTime expiresAt,
                         @NotBlank @Size(max=240) String reason) {}
    public record GrabRiskEdit(@NotNull @JsonFormat(pattern="yyyy-MM-dd'T'HH:mm:ss") LocalDateTime expiresAt, @NotBlank @Size(max=240) String reason) {}
}
