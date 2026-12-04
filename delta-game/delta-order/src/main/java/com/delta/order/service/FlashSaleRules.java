package com.delta.order.service;

import com.delta.common.exception.BusinessException;
import com.delta.common.utils.Money;
import com.delta.order.dto.FlashSaleHomeResponse.FlashSaleHomeItem;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Pure flash-sale window rules, row projection and admin input validation. */
final class FlashSaleRules {
    static final ZoneId SALE_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter WALL_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss");

    private FlashSaleRules() {}

    record ProductState(int status, Integer autoStatus) {
        boolean manual() { return autoStatus != null && autoStatus != status; }
    }
    record Activity(long id, long productId, String name, String productName, BigDecimal price,
                            int totalStock, int remainingStock, LocalDateTime startsAt, LocalDateTime endsAt,
                            boolean enabled, boolean sync, LocalDateTime createdAt) {
        boolean open(LocalDateTime now) { return enabled && !now.isBefore(startsAt) && now.isBefore(endsAt); }
        boolean pending(LocalDateTime now) { return enabled && now.isBefore(endsAt); }
        String status(LocalDateTime now) {
            if (!enabled) return "DISABLED";
            if (now.isBefore(startsAt)) return "UPCOMING";
            if (!now.isBefore(endsAt)) return "ENDED";
            return remainingStock <= 0 ? "SOLD_OUT" : "LIVE";
        }
    }
    record Listing(Activity activity, ProductState product) {}
    // 联动上下架的活动即使已结束，只要仍有自动上下架标记，就不能回退到普通购买。
    static boolean purchaseRestricted(List<Activity> activities, ProductState product, LocalDateTime now) {
        return activities.stream().anyMatch(a -> a.sync && a.enabled &&
                (a.pending(now) || (product != null && product.autoStatus != null)));
    }

    static boolean available(ProductState product, Activity open) {
        return product != null && (product.status == 1 || (open.sync && !product.manual()));
    }

    static Activity activity(ResultSet rs) throws SQLException {
        long id = rs.getLong("id");
        if (rs.wasNull()) return null;
        return new Activity(id, rs.getLong("product_id"), rs.getString("name"), rs.getString("product_name"),
                rs.getBigDecimal("price"), rs.getInt("total_stock"), rs.getInt("remaining_stock"),
                rs.getObject("starts_at", LocalDateTime.class), rs.getObject("ends_at", LocalDateTime.class),
                rs.getInt("status") == 1, rs.getInt("sync_product_status") == 1,
                rs.getObject("created_at", LocalDateTime.class));
    }

    static long epoch(LocalDateTime time) { return time.atZone(SALE_ZONE).toInstant().toEpochMilli(); }

    static FlashSaleHomeItem homeItem(Activity a, LocalDateTime now, String image, BigDecimal originalPrice, boolean published) {
        return new FlashSaleHomeItem(a.id, a.name, a.productId, a.productName, image, originalPrice, a.price,
                a.totalStock - a.remainingStock, a.totalStock, a.remainingStock,
                a.startsAt.format(WALL_TIME), a.endsAt.format(WALL_TIME), epoch(a.startsAt), epoch(a.endsAt),
                epoch(now), a.status(now), published, a.enabled, a.sync, a.createdAt);
    }

    static Map<String, Object> fields(Activity a, LocalDateTime now) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", a.id);
        row.put("name", a.name);
        row.put("productId", a.productId);
        row.put("productName", a.productName);
        row.put("price", a.price);
        row.put("totalStock", a.totalStock);
        row.put("remainingStock", a.remainingStock);
        row.put("startsAt", a.startsAt.format(WALL_TIME));
        row.put("endsAt", a.endsAt.format(WALL_TIME));
        row.put("startsAtMs", epoch(a.startsAt));
        row.put("endsAtMs", epoch(a.endsAt));
        row.put("serverNow", epoch(now));
        row.put("state", a.status(now));
        row.put("enabled", a.enabled);
        row.put("syncProductStatus", a.sync);
        row.put("createdAt", a.createdAt);
        return row;
    }

    static boolean flag(Map<String, Object> body, String name) { return Boolean.TRUE.equals(body.get(name)); }

    static Long positiveLong(Object value, String message) {
        try {
            long result = Long.parseLong(String.valueOf(value));
            if (result <= 0) throw new NumberFormatException();
            return result;
        } catch (IllegalArgumentException error) { throw new BusinessException(400, message); }
    }

    static int integer(Object value, int min, int max, String message) {
        try {
            int result = Integer.parseInt(String.valueOf(value));
            if (result < min || result > max) throw new NumberFormatException();
            return result;
        } catch (IllegalArgumentException error) { throw new BusinessException(400, message); }
    }

    static BigDecimal decimal(Object value, String message) {
        try {
            BigDecimal result = new BigDecimal(String.valueOf(value)).setScale(2, RoundingMode.UNNECESSARY);
            if (result.signum() <= 0 || result.compareTo(new BigDecimal("1000000")) > 0) throw new NumberFormatException();
            return Money.positive(result);
        } catch (IllegalArgumentException | ArithmeticException error) { throw new BusinessException(400, message); }
    }

    static LocalDateTime time(Object value, String message) {
        try {
            LocalDateTime parsed = LocalDateTime.parse(String.valueOf(value));
            if (parsed.getNano() != 0) throw new java.time.DateTimeException("seconds precision required");
            return parsed;
        } catch (java.time.DateTimeException error) {
            throw new BusinessException(400, message + "，格式为 yyyy-MM-ddTHH:mm:ss");
        }
    }

    static String required(Object value, String message, int max) {
        String result = value == null ? "" : String.valueOf(value).trim();
        if (result.isBlank() || result.length() > max) throw new BusinessException(400, message);
        return result;
    }
    static ProductState product(ResultSet rs) throws SQLException {
        return new ProductState(rs.getInt("product_status"), rs.getObject("auto_status", Integer.class));
    }

}
