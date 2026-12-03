package com.delta.marketing.wheel;

import java.time.LocalDateTime;
import java.util.List;

public final class LuckyWheelModels {
    private LuckyWheelModels() {}

    public enum PrizeType { COUPON, PHYSICAL, NONE }
    public enum RewardStatus { PENDING, FULFILLED }

    public record ActivityInput(String name, Boolean enabled, Integer maxChancesPerUser, String rules,
                                List<PrizeInput> prizes) {}
    public record PrizeInput(Long id, String name, String icon, PrizeType type, Long couponId,
                             Integer weight, Integer totalStock, Integer sortOrder) {}
    public record Activity(long id, String name, boolean enabled, int maxChancesPerUser, String rules,
                           List<Prize> prizes) {}
    public record Prize(long id, String name, String icon, PrizeType type, Long couponId, int weight,
                        int totalStock, int remainingStock, int sortOrder) {}
    public record PublicPrize(long id, String name, String icon, PrizeType type) {}
    public record OrderWheel(Long activityId, String activityName, String rules, int availableChances,
                             List<PublicPrize> prizes, DrawResult result) {}
    public record DrawResult(long prizeId, String prizeName, PrizeType type, RewardStatus status, long recordId) {}
    public record WinningRecord(long id, long orderId, long userId, long activityId, long prizeId, String prizeName,
                                String prizeIcon, PrizeType type, RewardStatus status, Long userCouponId,
                                Long fulfilledBy, LocalDateTime fulfilledAt, LocalDateTime createdAt) {
        DrawResult result() {
            return new DrawResult(prizeId, prizeName, type, status, id);
        }
    }
    public record CustomerRecord(long recordId, long orderId, long activityId, long prizeId, String prizeName,
                                 String prizeIcon, PrizeType type, RewardStatus status, LocalDateTime createdAt) {}
}
