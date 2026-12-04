package com.delta.marketing.wheel;

import com.delta.common.file.service.PublicImageEvents;
import static com.delta.marketing.wheel.LuckyWheelModels.*;

import com.delta.common.exception.BusinessException;
import com.delta.marketing.service.CouponService;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class LuckyWheelService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<String> DRAWABLE = Set.of("PAID", "ASSIGNED", "ACCEPTED", "WAITING_TEAMMATE",
            "IN_PROGRESS", "COMPLETED", "CONFIRMED", "REVIEWED", "ARBITRATED");
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher mediaEvents;

    private final LuckyWheelStore store;
    private final CouponService coupons;

    @Transactional(propagation = Propagation.MANDATORY)
    public void onPaid(long orderId, long userId) {
        store.grant(orderId, userId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void onRefunded(long orderId) {
        store.revoke(orderId);
    }

    @Transactional(readOnly = true)
    public OrderWheel forOrder(long orderId, long userId) {
        var order = ownedOrder(orderId, userId, false);
        var chance = store.chance(orderId, userId, false);
        if (chance == null) return new OrderWheel(null, "", "", 0, List.of(), null);
        var activity = store.activity(chance.activityId(), false);
        var record = "USED".equals(chance.status()) ? store.drawn(chance.id()) : null;
        if (activity == null)
            return new OrderWheel(null, "", "", 0, List.of(), record == null ? null : record.result());
        int available = available(order, chance, activity, userId, orderId) ? 1 : 0;
        var prizes = store.prizes(activity.id()).stream()
                .map(p -> new PublicPrize(p.id(), p.name(), p.icon(), p.type())).toList();
        return new OrderWheel(activity.id(), activity.name(), activity.rules(), available, prizes,
                record == null ? null : record.result());
    }

    /** Order -> chance -> activity -> prize/template. No wallet or payment-row acquisition here.
     * Activity serializes global stock, admin edits and per-user caps across different orders.
     * READ_COMMITTED makes the cap and refund check see committed state after waiting on row locks. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DrawResult draw(long orderId, long userId) {
        // 校验订单归属后再取抽奖资格；用过的资格返回原开奖记录，不重新扣库存或发券。
        var order = ownedOrder(orderId, userId, true);
        var chance = store.chance(orderId, userId, true);
        if (chance == null) throw unavailable();
        if ("USED".equals(chance.status())) {
            var result = store.drawn(chance.id());
            if (result == null) throw new IllegalStateException("Used chance has no result");
            return result.result();
        }
        if (!"AVAILABLE".equals(chance.status()) || !DRAWABLE.contains(order.status())
                || store.hasPendingOrCompletedRefund(orderId)) throw unavailable();
        var activity = store.activity(chance.activityId(), true);
        if (activity == null || !activity.enabled()) throw unavailable();
        if (store.drawsByUser(userId, activity.id()) >= activity.maxChancesPerUser())
            throw new BusinessException(409, "已达本活动的个人抽奖上限");

        var prizes = store.prizes(activity.id());
        var fallback = prizes.stream().filter(p -> p.type() == PrizeType.NONE).findFirst()
                .orElseThrow(() -> new IllegalStateException("Lucky wheel requires one NONE prize"));
        long total = prizes.stream().mapToLong(Prize::weight).sum();
        var prize = weightedPrize(prizes, RANDOM.nextLong(total));
        Long userCouponId = null;
        if (prize.type() != PrizeType.NONE && prize.remainingStock() <= 0) {
            prize = fallback;
        } else if (prize.type() == PrizeType.COUPON) {
            // Coupon limits still apply. Normal business unavailability maps this segment to NONE,
            // not a re-roll. An unexpected database error must instead roll back the whole draw.
            userCouponId = coupons.tryIssueWheelPrize(prize.couponId(), userId);
            if (userCouponId == null) prize = fallback;
        }
        if (prize.type() != PrizeType.NONE && !store.decrementStock(prize.id()))
            throw new IllegalStateException("Prize stock changed under activity lock");
        var status = prize.type() == PrizeType.PHYSICAL ? RewardStatus.PENDING : RewardStatus.FULFILLED;
        long recordId = store.insertRecord(chance.id(), orderId, userId, activity.id(), prize, status, userCouponId);
        store.use(chance.id());
        return new DrawResult(prize.id(), prize.name(), prize.type(), status, recordId);
    }

    static Prize weightedPrize(List<Prize> prizes, long ticket) {
        if (ticket < 0) throw new IllegalArgumentException("Negative random ticket");
        for (var prize : prizes) {
            if (ticket < prize.weight()) return prize;
            ticket -= prize.weight();
        }
        throw new IllegalArgumentException("Random ticket outside total weight");
    }

    public List<CustomerRecord> customerRecords(long userId, Long beforeId, int size) {
        return store.userRecords(userId, beforeId, pageSize(size)).stream()
                .map(r -> new CustomerRecord(r.id(), r.orderId(), r.activityId(), r.prizeId(), r.prizeName(),
                        r.prizeIcon(), r.type(), r.status(), r.createdAt())).toList();
    }

    @Transactional(readOnly = true)
    public List<Activity> activities(Long beforeId, int size) {
        return store.activities(beforeId, pageSize(size));
    }

    public List<WinningRecord> records(Long activityId, Long beforeId, int size) {
        return store.records(activityId, beforeId, pageSize(size));
    }

    // 更新奖项沿用已发放数量，保留已有奖项的类型与绑定券；下架不改写历史中奖。
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Activity save(Long id, ActivityInput input) {
        if (input == null || input.enabled() == null) throw invalid("必须指定活动启用状态");
        String name = text(input.name(), 100, true, "活动名称");
        String rules = text(input.rules(), 2000, false, "活动规则");
        int maximum = integer(input.maxChancesPerUser(), 1, 1000, "个人抽奖上限");
        if (input.prizes() == null || input.prizes().size() < 2 || input.prizes().size() > 12)
            throw invalid("请配置 2 至 12 个奖项");
        var prizes = input.prizes().stream().map(this::validatePrize).toList();
        if (prizes.stream().filter(p -> p.type() == PrizeType.NONE).count() != 1)
            throw invalid("必须配置且仅可配置一个谢谢参与奖项");
        if (prizes.stream().noneMatch(p -> p.weight() > 0)) throw invalid("至少一个奖项的权重必须大于 0");
        if (input.enabled() && prizes.stream().noneMatch(p -> p.type() != PrizeType.NONE
                && p.weight() > 0 && p.totalStock() > 0))
            throw invalid("启用活动前至少配置一个有库存和权重的实际奖项");

        var current = new HashMap<Long, Prize>();
        if (id != null) {
            if (store.activity(id, true) == null) throw new BusinessException(404, "转盘活动不存在");
            store.prizes(id).forEach(p -> current.put(p.id(), p));
        }
        var seen = new HashSet<Long>();
        for (var prize : prizes) {
            if (prize.id() == null) continue;
            var previous = current.get(prize.id());
            if (!seen.add(prize.id()) || previous == null)
                throw invalid("奖项不存在、不属于当前活动或重复");
            if (previous.type() != prize.type() || !Objects.equals(previous.couponId(), prize.couponId()))
                throw invalid("奖项类型或优惠券不能原地更换，请移除后新增");
            if (prize.totalStock() < previous.totalStock() - previous.remainingStock())
                throw invalid("奖项总库存不能小于已发放数量");
        }

        long activityId;
        if (id == null) {
            activityId = store.insertActivity(name, input.enabled(), maximum, rules);
        } else {
            activityId = id;
            store.updateActivity(activityId, name, input.enabled(), maximum, rules);
        }
        for (var prize : prizes) {
            if (prize.id() == null) {
                store.insertPrize(activityId, prize);
            } else {
                var previous = current.get(prize.id());
                store.updatePrize(prize, prize.totalStock() - (previous.totalStock() - previous.remainingStock()));
            }
        }
        current.keySet().stream().filter(existing -> !seen.contains(existing)).forEach(store::retirePrize);
        PublicImageEvents.detached(mediaEvents,
                current.values().stream().flatMap(prize -> PublicImageEvents.fields(prize.icon()).stream()).toList(),
                prizes.stream().flatMap(prize -> PublicImageEvents.fields(prize.icon()).stream()).toList());
        return store.withPrizes(store.activity(activityId, false));
    }

    // 人工核销仅用于实物或服务奖项，重复核销返回已完成的记录。
    @Transactional
    public WinningRecord fulfill(long recordId, long operatorId) {
        var record = store.record(recordId, true);
        if (record == null) throw new BusinessException(404, "中奖记录不存在");
        if (record.type() != PrizeType.PHYSICAL) throw invalid("仅实物或服务奖项支持核销");
        if (record.status() == RewardStatus.FULFILLED) return record;
        store.fulfill(recordId, operatorId);
        return store.record(recordId, false);
    }

    private PrizeInput validatePrize(PrizeInput p) {
        if (p == null || p.type() == null) throw invalid("奖品类型无效");
        String name = text(p.name(), 100, true, "奖品名称");
        String icon = text(p.icon(), 500, false, "奖品图标");
        if (!icon.isEmpty() && !icon.matches("/file/(?:[A-Za-z0-9_-]+/)*[A-Za-z0-9_-]+\\.(?i:png|jpe?g|gif|webp|avif)"))
            throw invalid("奖品图标须为本站上传相对路径 /file/…");
        int weight = integer(p.weight(), 0, 1_000_000, "奖品权重");
        int stock = integer(p.totalStock(), 0, 1_000_000, "奖品总库存");
        if (p.type() == PrizeType.NONE && stock != 0) throw invalid("谢谢参与不设置库存");
        if (p.type() == PrizeType.COUPON) {
            if (p.couponId() == null || !store.eligibleCoupon(p.couponId())) throw invalid("优惠券模板不存在");
        } else if (p.couponId() != null) throw invalid("仅优惠券奖品可关联优惠券模板");
        int sort = p.sortOrder() == null ? 0 : integer(p.sortOrder(), 0, 10_000, "奖品排序");
        return new PrizeInput(p.id(), name, icon, p.type(), p.couponId(), weight, stock, sort);
    }

    private LuckyWheelStore.UserOrder ownedOrder(long orderId, long userId, boolean write) {
        var order = store.ownedOrder(orderId, userId, write);
        if (order == null) throw new BusinessException(404, "订单不存在");
        return order;
    }

    private boolean available(LuckyWheelStore.UserOrder order, LuckyWheelStore.Chance chance, Activity activity,
                              long userId, long orderId) {
        return "AVAILABLE".equals(chance.status()) && activity.enabled() && DRAWABLE.contains(order.status())
                && !store.hasPendingOrCompletedRefund(orderId)
                && store.drawsByUser(userId, activity.id()) < activity.maxChancesPerUser();
    }

    private static BusinessException unavailable() {
        return new BusinessException(409, "当前订单没有可用抽奖资格");
    }

    private static int pageSize(int n) {
        return integer(n, 1, 200, "每页数量");
    }

    private static int integer(Integer value, int min, int max, String field) {
        if (value == null || value < min || value > max) throw invalid(field + "超出允许范围");
        return value;
    }

    private static String text(String value, int max, boolean required, String field) {
        String v = value == null ? "" : value.strip();
        if ((required && v.isEmpty()) || v.length() > max) throw invalid(field + "无效");
        return v;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(400, message);
    }
}
