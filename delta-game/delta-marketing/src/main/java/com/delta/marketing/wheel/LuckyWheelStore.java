package com.delta.marketing.wheel;

import static com.delta.marketing.wheel.LuckyWheelModels.*;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class LuckyWheelStore {
    private static final String PRIZE = "id,name,icon,type,coupon_id,weight,total_stock,remaining_stock,sort_order";
    private static final String ACTIVITY = "id,name,enabled,max_chances_per_user,rules";
    private static final String RECORD = "id,order_id,user_id,activity_id,prize_id,prize_name,prize_icon,type,status,"
            + "user_coupon_id,fulfilled_by,fulfilled_at,created_at";
    private static final RowMapper<Prize> PRIZE_MAPPER = (rs, i) -> new Prize(rs.getLong("id"), rs.getString("name"),
            rs.getString("icon"), PrizeType.valueOf(rs.getString("type")), rs.getObject("coupon_id", Long.class),
            rs.getInt("weight"), rs.getInt("total_stock"), rs.getInt("remaining_stock"), rs.getInt("sort_order"));
    private static final RowMapper<Activity> ACTIVITY_MAPPER = (rs, i) -> new Activity(rs.getLong("id"),
            rs.getString("name"), rs.getBoolean("enabled"), rs.getInt("max_chances_per_user"), rs.getString("rules"),
            List.of());
    private static final RowMapper<WinningRecord> RECORD_MAPPER = (rs, i) -> new WinningRecord(rs.getLong("id"),
            rs.getLong("order_id"), rs.getLong("user_id"), rs.getLong("activity_id"), rs.getLong("prize_id"),
            rs.getString("prize_name"), rs.getString("prize_icon"), PrizeType.valueOf(rs.getString("type")),
            RewardStatus.valueOf(rs.getString("status")), rs.getObject("user_coupon_id", Long.class),
            rs.getObject("fulfilled_by", Long.class), rs.getObject("fulfilled_at", LocalDateTime.class),
            rs.getObject("created_at", LocalDateTime.class));
    private final JdbcTemplate jdbc;

    List<Activity> activities(Long beforeId, int size) {
        return jdbc.query("SELECT " + ACTIVITY + " FROM lucky_wheel_activity WHERE id<? ORDER BY id DESC LIMIT ?",
                ACTIVITY_MAPPER, cursor(beforeId), size).stream().map(this::withPrizes).toList();
    }

    Activity activity(long id, boolean lock) {
        return first(jdbc.query("SELECT " + ACTIVITY + " FROM lucky_wheel_activity WHERE id=?" + lock(lock),
                ACTIVITY_MAPPER, id));
    }

    Activity withPrizes(Activity a) {
        return new Activity(a.id(), a.name(), a.enabled(), a.maxChancesPerUser(), a.rules(), prizes(a.id()));
    }

    List<Prize> prizes(long id) {
        return jdbc.query("SELECT " + PRIZE + " FROM lucky_wheel_prize WHERE activity_id=? AND active=1 ORDER BY sort_order,id",
                PRIZE_MAPPER, id);
    }

    long insertActivity(String name, boolean enabled, int maximum, String rules) {
        return insert("INSERT INTO lucky_wheel_activity(name,enabled,max_chances_per_user,rules) VALUES(?,?,?,?)",
                name, enabled, maximum, rules);
    }

    void updateActivity(long id, String name, boolean enabled, int maximum, String rules) {
        jdbc.update("UPDATE lucky_wheel_activity SET name=?,enabled=?,max_chances_per_user=?,rules=? WHERE id=?",
                name, enabled, maximum, rules, id);
    }

    void insertPrize(long activityId, PrizeInput p) {
        jdbc.update("INSERT INTO lucky_wheel_prize(activity_id,name,icon,type,coupon_id,weight,total_stock,"
                        + "remaining_stock,sort_order) VALUES(?,?,?,?,?,?,?,?,?)",
                activityId, p.name(), p.icon(), p.type().name(), p.couponId(), p.weight(), p.totalStock(),
                p.totalStock(), p.sortOrder());
    }

    void updatePrize(PrizeInput p, int remaining) {
        jdbc.update("UPDATE lucky_wheel_prize SET name=?,icon=?,weight=?,total_stock=?,remaining_stock=?,sort_order=? WHERE id=?",
                p.name(), p.icon(), p.weight(), p.totalStock(), remaining, p.sortOrder(), p.id());
    }

    void retirePrize(long prizeId) {
        jdbc.update("UPDATE lucky_wheel_prize SET active=0 WHERE id=?", prizeId);
    }

    boolean eligibleCoupon(long id) {
        return !jdbc.queryForList("SELECT id FROM coupon_template WHERE id=?", Long.class, id).isEmpty();
    }

    /** Caller already holds the order lock from the verified payment handler. */
    void grant(long orderId, long userId) {
        // Use a non-locking association read. INSERT ... SELECT under InnoDB REPEATABLE READ
        // can lock product/activity rows and reverse the draw/coupon lock order.
        var activityIds = jdbc.queryForList("""
                SELECT a.id FROM `order` o
                JOIN `user` u ON u.id=o.user_id AND u.is_guest=0 AND u.deleted=0 AND u.status=1
                JOIN product p ON p.id=o.product_id AND p.lucky_wheel_enabled=1
                JOIN lucky_wheel_activity a ON a.id=p.lucky_wheel_id AND a.enabled=1
                WHERE o.id=? AND o.user_id=? AND o.status='PAID' AND o.deleted=0
                  AND EXISTS (SELECT 1 FROM payment pay WHERE pay.order_id=o.id AND pay.user_id=o.user_id
                        AND pay.biz_type='ORDER' AND pay.status='PAID' AND pay.amount=o.amount)
                """, Long.class, orderId, userId);
        if (!activityIds.isEmpty())
            jdbc.update("INSERT INTO lucky_wheel_chance(order_id,user_id,activity_id,status) VALUES(?,?,?,'AVAILABLE')"
                    + " ON DUPLICATE KEY UPDATE id=id", orderId, userId, activityIds.get(0));
    }

    // 退款只作废尚未使用的资格，不回收已经发出的奖品。
    void revoke(long orderId) {
        jdbc.update("UPDATE lucky_wheel_chance SET status='VOID',voided_at=CURRENT_TIMESTAMP "
                + "WHERE order_id=? AND status='AVAILABLE'", orderId);
    }

    record UserOrder(String status) {}
    record Chance(long id, long activityId, String status) {}

    UserOrder ownedOrder(long orderId, long userId, boolean lock) {
        return first(jdbc.query("SELECT status FROM `order` WHERE id=? AND user_id=? AND deleted=0" + lock(lock),
                (rs, i) -> new UserOrder(rs.getString("status")), orderId, userId));
    }

    boolean hasPendingOrCompletedRefund(long orderId) {
        return !jdbc.queryForList("SELECT id FROM refund_request WHERE order_id=? AND "
                + com.delta.common.order.OrderLifecycleGuard.BLOCKING_REFUND + " LIMIT 1", Long.class, orderId).isEmpty();
    }

    Chance chance(long orderId, long userId, boolean lock) {
        return first(jdbc.query("SELECT id,activity_id,status FROM lucky_wheel_chance WHERE order_id=? AND user_id=?" + lock(lock),
                (rs, i) -> new Chance(rs.getLong("id"), rs.getLong("activity_id"), rs.getString("status")), orderId, userId));
    }

    long drawsByUser(long userId, long activityId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM lucky_wheel_record WHERE user_id=? AND activity_id=?",
                Long.class, userId, activityId);
    }

    boolean decrementStock(long prizeId) {
        return jdbc.update("UPDATE lucky_wheel_prize SET remaining_stock=remaining_stock-1 WHERE id=? AND remaining_stock>0",
                prizeId) == 1;
    }

    void use(long chanceId) {
        if (jdbc.update("UPDATE lucky_wheel_chance SET status='USED',used_at=CURRENT_TIMESTAMP "
                + "WHERE id=? AND status='AVAILABLE'", chanceId) != 1) throw new IllegalStateException("Chance already changed");
    }

    WinningRecord drawn(long chanceId) {
        return first(jdbc.query("SELECT " + RECORD + " FROM lucky_wheel_record WHERE chance_id=?", RECORD_MAPPER, chanceId));
    }

    long insertRecord(long chanceId, long orderId, long userId, long activityId, Prize prize, RewardStatus status,
                      Long userCouponId) {
        return insert("INSERT INTO lucky_wheel_record(chance_id,order_id,user_id,activity_id,prize_id,prize_name,"
                        + "prize_icon,type,status,user_coupon_id,fulfilled_at) VALUES(?,?,?,?,?,?,?,?,?,?,"
                        + "CASE WHEN ?='FULFILLED' AND ?='COUPON' THEN CURRENT_TIMESTAMP ELSE NULL END)",
                chanceId, orderId, userId, activityId, prize.id(), prize.name(), prize.icon(), prize.type().name(),
                status.name(), userCouponId, status.name(), prize.type().name());
    }

    List<WinningRecord> userRecords(long userId, Long beforeId, int size) {
        return jdbc.query("SELECT " + RECORD + " FROM lucky_wheel_record WHERE user_id=? AND id<? ORDER BY id DESC LIMIT ?",
                RECORD_MAPPER, userId, cursor(beforeId), size);
    }

    List<WinningRecord> records(Long activityId, Long beforeId, int size) {
        if (activityId == null)
            return jdbc.query("SELECT " + RECORD + " FROM lucky_wheel_record WHERE id<? ORDER BY id DESC LIMIT ?",
                    RECORD_MAPPER, cursor(beforeId), size);
        return jdbc.query("SELECT " + RECORD + " FROM lucky_wheel_record WHERE activity_id=? AND id<? ORDER BY id DESC LIMIT ?",
                RECORD_MAPPER, activityId, cursor(beforeId), size);
    }

    WinningRecord record(long id, boolean lock) {
        return first(jdbc.query("SELECT " + RECORD + " FROM lucky_wheel_record WHERE id=?" + lock(lock), RECORD_MAPPER, id));
    }

    void fulfill(long id, long operatorId) {
        jdbc.update("UPDATE lucky_wheel_record SET status='FULFILLED',fulfilled_by=?,fulfilled_at=CURRENT_TIMESTAMP "
                + "WHERE id=? AND type='PHYSICAL' AND status='PENDING'", operatorId, id);
    }

    private long insert(String sql, Object... params) {
        var holder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement stmt = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < params.length; i++) stmt.setObject(i + 1, params[i]);
            return stmt;
        }, holder);
        return holder.getKey().longValue();
    }

    private static String lock(boolean lock) {
        return lock ? " FOR UPDATE" : "";
    }

    private static long cursor(Long beforeId) {
        return beforeId == null ? Long.MAX_VALUE : beforeId;
    }

    private static <T> T first(List<T> rows) {
        return rows.isEmpty() ? null : rows.get(0);
    }
}
