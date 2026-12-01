package com.delta.order.service;

import com.delta.common.exception.BusinessException;
import com.delta.common.tenant.LeasedTenantJobs;
import com.delta.common.utils.Money;
import com.delta.product.service.ProductSkuService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

@Service
public class FlashSaleService {
    private static final ZoneId SALE_ZONE = ZoneId.of("Asia/Shanghai");
    private static final int MANUAL_OVERRIDE = -1;
    private static final java.time.format.DateTimeFormatter WALL_TIME =
            java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss");
    private static final String PRODUCT_ROWS = """
            SELECT f.*,p.name AS product_name,p.status AS product_status,p.flash_sale_auto_status AS auto_status
            FROM product p LEFT JOIN flash_sale_activity f ON p.id=f.product_id
            """;

    private final JdbcTemplate jdbc;
    private final ProductSkuService skus;
    private final ObjectProvider<LeasedTenantJobs> jobs;
    private final TransactionTemplate transactions;
    private final Clock clock;

    @Autowired
    public FlashSaleService(JdbcTemplate jdbc, ProductSkuService skus, ObjectProvider<LeasedTenantJobs> jobs,
                            PlatformTransactionManager manager) {
        this(jdbc, skus, jobs, manager, Clock.system(SALE_ZONE));
    }

    public FlashSaleService(JdbcTemplate jdbc, ProductSkuService skus, ObjectProvider<LeasedTenantJobs> jobs,
                            PlatformTransactionManager manager, Clock clock) {
        this.jdbc = jdbc;
        this.skus = skus;
        this.jobs = jobs;
        this.transactions = new TransactionTemplate(manager);
        this.transactions.setIsolationLevel(TransactionTemplate.ISOLATION_READ_COMMITTED);
        this.clock = clock;
    }

    public record Offer(long activityId, BigDecimal price, long endsAtMs, long serverNow) {}
    public record Reservation(long activityId, long userId, BigDecimal price) {}
    private record ProductState(int status, Integer autoStatus) {
        boolean manual() { return autoStatus != null && autoStatus != status; }
    }
    private record Activity(long id, long productId, String name, String productName, BigDecimal price,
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
    private record Listing(Activity activity, ProductState product) {}

    public boolean hasClaim(long orderId) {
        return !jdbc.queryForList("SELECT id FROM flash_sale_claim WHERE order_id=? LIMIT 1", Long.class, orderId).isEmpty();
    }

    public List<Map<String, Object>> list() {
        LocalDateTime now = now();
        return jdbc.query("""
                SELECT f.*,p.name AS product_name FROM flash_sale_activity f LEFT JOIN product p ON p.id=f.product_id
                ORDER BY f.created_at DESC,f.id DESC
                """, (rs, n) -> fields(activity(rs), now));
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> save(Long id, Map<String, Object> body) {
        Long productId = positiveLong(body.get("productId"), "请选择秒杀商品");
        String name = required(body.get("name"), "请填写活动名称", 80);
        BigDecimal price = decimal(body.get("price"), "秒杀价格必须大于 0");
        int stock = integer(body.get("stock"), 1, 1_000_000, "秒杀库存必须为 1 至 1000000");
        LocalDateTime startsAt = time(body.get("startsAt"), "请填写开始时间");
        LocalDateTime endsAt = time(body.get("endsAt"), "请填写结束时间");
        if (!startsAt.isBefore(endsAt)) throw new BusinessException(400, "结束时间必须晚于开始时间");
        boolean enabled = flag(body, "enabled"), sync = flag(body, "syncProductStatus");

        // Checkout, SKU publication and reconciliation all acquire the product first.
        // A reassignment locks both products in ascending ID order; re-read after waiting.
        Long oldProduct = id == null ? productId : activityProduct(id);
        Map<Long, ProductState> locked = new HashMap<>();
        for (Long key : new TreeSet<>(List.of(oldProduct, productId))) locked.put(key, lockProduct(key));
        ProductState product = locked.get(productId);
        if (product == null) throw new BusinessException(400, "秒杀商品不存在");
        Activity previous = id == null ? null : readLockedActivity(id, oldProduct);
        var productActivities = activities(productId);
        LocalDateTime checkedAt = now();
        if (enabled && product.status != 1 && !sync)
            throw new BusinessException(400, "秒杀商品已下架");
        if (enabled) {
            if (!skus.manage(productId).isEmpty()) throw new BusinessException(409, "已配置规格的商品不能启用秒杀");
            if (productActivities.stream().anyMatch(a -> !Objects.equals(a.id, id) && a.enabled &&
                    startsAt.isBefore(a.endsAt) && a.startsAt.isBefore(endsAt)))
                throw new BusinessException(409, "该商品已有时间重叠的秒杀活动");
            if (endsAt.isAfter(checkedAt) && productActivities.stream().anyMatch(a ->
                    !Objects.equals(a.id, id) && a.pending(checkedAt) && a.sync != sync))
                throw new BusinessException(409, "同一商品未结束的活动须使用相同的上下架设置");
        }
        long savedId;
        if (previous == null) {
            var key = new GeneratedKeyHolder();
            jdbc.update(connection -> {
                var statement = connection.prepareStatement("""
                        INSERT INTO flash_sale_activity(name,product_id,price,total_stock,remaining_stock,starts_at,ends_at,status,sync_product_status)
                        VALUES(?,?,?,?,?,?,?,?,?)
                        """, new String[]{"id"});
                Object[] values = {name, productId, price, stock, stock, startsAt, endsAt, enabled ? 1 : 0, sync ? 1 : 0};
                for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
                return statement;
            }, key);
            savedId = Objects.requireNonNull(key.getKey()).longValue();
        } else {
            if (!oldProduct.equals(productId) && hasParticipants(id))
                throw new BusinessException(409, "已有用户参与，不能更换商品");
            int consumed = previous.totalStock - previous.remainingStock;
            if (stock < consumed) throw new BusinessException(409, "库存不能低于已占用名额");
            jdbc.update("""
                    UPDATE flash_sale_activity SET name=?,product_id=?,price=?,total_stock=?,remaining_stock=?,
                    starts_at=?,ends_at=?,status=?,sync_product_status=? WHERE id=?
                    """, name, productId, price, stock, stock - consumed, startsAt, endsAt, enabled ? 1 : 0,
                    sync ? 1 : 0, id);
            savedId = id;
        }

        LocalDateTime now = now();
        boolean previousManaged = previous != null && previous.sync && previous.enabled;
        if (!oldProduct.equals(productId))
            reconcileLocked(oldProduct, locked.get(oldProduct), now, previousManaged, false);
        reconcileLocked(productId, product, now, previousManaged && !enabled && sync && oldProduct.equals(productId),
                previousManaged && !sync && oldProduct.equals(productId));
        return fields(readLockedActivity(savedId, productId), now);
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void delete(Long id) {
        long productId = activityProduct(id);
        ProductState product = lockProduct(productId);
        Activity previous = readLockedActivity(id, productId);
        if (hasParticipants(id)) throw new BusinessException(409, "已有用户参与过该活动，不能删除，可停用");
        jdbc.update("DELETE FROM flash_sale_activity WHERE id=?", id);
        reconcileLocked(productId, product, now(), previous.sync && previous.enabled, false);
    }

    public Map<String, Object> activeForProduct(Long productId, Long userId) {
        List<Listing> rows = jdbc.query(PRODUCT_ROWS + " WHERE p.id=? AND p.deleted=0 ORDER BY f.starts_at,f.id",
                (rs, n) -> new Listing(activity(rs), product(rs)), productId);
        LocalDateTime now = now();
        List<Activity> activities = rows.stream().map(Listing::activity).filter(Objects::nonNull).toList();
        Activity open = activities.stream().filter(a -> a.open(now)).findFirst().orElse(null);
        Activity display = open != null ? open : activities.stream().filter(a -> a.pending(now)).findFirst()
                .orElseGet(() -> activities.stream().filter(a -> a.enabled).reduce((a, b) -> b).orElse(null));
        Map<String, Object> result = display == null ? new LinkedHashMap<>() : fields(display, now);
        ProductState product = rows.isEmpty() ? null : rows.get(0).product;
        boolean visible = open != null && available(product, open);
        result.put("productId", productId);
        result.put("active", visible);
        result.put("purchaseRestricted", purchaseRestricted(activities, product, now));
        result.put("serverNow", epoch(now));
        result.putIfAbsent("state", "NONE");
        if (open != null && !visible) result.put("state", "UNAVAILABLE");
        activities.stream().filter(Activity::enabled)
                .flatMap(a -> java.util.stream.Stream.of(a.startsAt, a.endsAt)).filter(now::isBefore)
                .min(Comparator.naturalOrder()).ifPresent(next -> result.put("nextTransitionAt", epoch(next)));
        if (userId != null && visible) result.put("claimed", claimed(open.id, userId));
        return result;
    }

    public Map<String, Object> home() {
        LocalDateTime now = now();
        List<Map<String, Object>> entries = jdbc.query(PRODUCT_ROWS + """
                WHERE p.deleted=0 AND f.status=1 AND f.ends_at>?
                AND (p.status=1 OR (f.sync_product_status=1 AND (p.flash_sale_auto_status IS NULL OR p.flash_sale_auto_status=p.status)))
                ORDER BY CASE WHEN f.starts_at<=? THEN 0 ELSE 1 END,f.starts_at,f.id LIMIT 12
                """, (rs, n) -> {
            Activity activity = activity(rs);
            ProductState product = product(rs);
            Map<String, Object> item = fields(activity, now);
            item.put("published", product.status == 1);
            return item;
        }, now, now);
        return Map.of("serverNow", epoch(now), "items", entries);
    }

    public Offer offer(Long productId, Long userId) {
        var result = activeForProduct(productId, userId);
        if (Boolean.TRUE.equals(result.get("active"))) {
            if (epoch(now()) >= (long) result.get("endsAtMs"))
                throw new BusinessException(409, "秒杀活动已结束，请重新核对报价");
            if (Boolean.TRUE.equals(result.get("claimed"))) throw new BusinessException(409, "该账号已参加过本次秒杀");
            if ((int) result.get("remainingStock") <= 0) throw new BusinessException(409, "秒杀名额已抢完");
            return new Offer((long) result.get("id"), (BigDecimal) result.get("price"),
                    (long) result.get("endsAtMs"), (long) result.get("serverNow"));
        }
        if (Boolean.TRUE.equals(result.get("purchaseRestricted")))
            throw new BusinessException(409, "该商品仅在秒杀活动开放时可购买");
        return null;
    }

    public BigDecimal activePrice(Long productId, Long userId) {
        Offer offer = offer(productId, userId);
        return offer == null ? null : offer.price;
    }

    /** Called inside checkout, before taking any SKU/activity/claim locks. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void prepareProductForOrder(long productId) {
        ProductState product = lockProduct(productId);
        if (product != null) reconcileLocked(productId, product, now(), false, false);
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Reservation reserveIfActive(Long userId, Long productId) {
        ProductState product = lockProduct(productId);
        List<Activity> activities = activities(productId);
        LocalDateTime now = now(); // capture after waiting on the product lock and reading its activities
        Activity open = activities.stream().filter(a -> a.open(now)).findFirst().orElse(null);
        if (open == null || !available(product, open)) {
            if (purchaseRestricted(activities, product, now))
                throw new BusinessException(409, "该商品仅在秒杀活动开放时可购买");
            return null;
        }
        if (claimed(open.id, userId)) throw new BusinessException(409, "该账号已参加过本次秒杀");
        LocalDateTime reservedAt = now();
        int stock = jdbc.update("""
                UPDATE flash_sale_activity SET remaining_stock=remaining_stock-1
                WHERE id=? AND status=1 AND remaining_stock>0 AND starts_at<=? AND ends_at>?
                """, open.id, reservedAt, reservedAt);
        if (stock == 0) throw new BusinessException(409, "秒杀名额已抢完或活动已结束");
        try {
            jdbc.update("INSERT INTO flash_sale_claim(activity_id,user_id,price,status) VALUES(?,?,?,'RESERVED')", open.id, userId, open.price);
        } catch (org.springframework.dao.DuplicateKeyException error) {
            throw new BusinessException(409, "该账号已参加过本次秒杀");
        }
        return new Reservation(open.id, userId, open.price);
    }

    public void attachOrder(Reservation reservation, Long orderId) {
        if (reservation == null) return;
        int changed = jdbc.update("""
                UPDATE flash_sale_claim SET order_id=?,status='ORDERED'
                WHERE activity_id=? AND user_id=? AND status='RESERVED' AND order_id IS NULL
                """, orderId, reservation.activityId, reservation.userId);
        if (changed != 1) throw new BusinessException(409, "秒杀名额已被其他订单占用");
    }

    @Scheduled(fixedDelayString = "${delta.flash-sale.sync-delay-ms:1000}", initialDelay = 1000)
    public void syncVisibility() {
        jobs.getObject().run("flash-sale-visibility", this::syncVisibilityForTenant);
    }

    void syncVisibilityForTenant() {
        List<Long> products = jdbc.queryForList("""
                SELECT DISTINCT f.product_id FROM flash_sale_activity f JOIN product p ON p.id=f.product_id
                WHERE f.sync_product_status=1 AND f.status=1 AND p.deleted=0
                AND ((f.ends_at>? AND (p.flash_sale_auto_status IS NULL OR p.flash_sale_auto_status<>-1))
                    OR (p.flash_sale_auto_status IS NOT NULL AND p.status=1))
                ORDER BY f.product_id
                """, Long.class, now());
        for (long productId : products) {
            LeasedTenantJobs.checkpoint();
            transactions.executeWithoutResult(tx -> {
                ProductState product = lockProduct(productId);
                reconcileLocked(productId, product, now(), false, false);
            });
        }
    }

    private void reconcileLocked(long productId, ProductState product, LocalDateTime now,
                                 boolean removedEnabledActivity, boolean optedOut) {
        if (product == null) return;
        List<Activity> activities = activities(productId);
        Integer marker = product.autoStatus;
        boolean futureSync = activities.stream().anyMatch(a -> a.sync && a.pending(now));
        if (!futureSync && (optedOut || removedEnabledActivity || activities.stream().noneMatch(a -> a.sync && a.enabled))) {
            if (marker != null) {
                int status = removedEnabledActivity && !optedOut ? 0 : product.status;
                jdbc.update("UPDATE product SET status=?,flash_sale_auto_status=NULL WHERE id=?", status, productId);
            }
            return;
        }
        if (!futureSync && marker == null) return; // historical activities never acquire ownership
        int target = activities.stream().anyMatch(a -> a.sync && a.open(now)) ? 1 : 0;
        if (product.status == 0 && product.manual()) {
            // Never automatically republish a product that an operator manually took down.
            if (marker != MANUAL_OVERRIDE)
                jdbc.update("UPDATE product SET flash_sale_auto_status=? WHERE id=?", MANUAL_OVERRIDE, productId);
            return;
        }
        if (marker == null || marker != target || product.status != target)
            jdbc.update("UPDATE product SET status=?,flash_sale_auto_status=? WHERE id=?", target, target, productId);
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 30000)
    public void releaseExpired() {
        jobs.getObject().run("flash-sale-release", this::releaseForTenant);
    }

    private void releaseForTenant() {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT c.id,c.activity_id,f.product_id FROM flash_sale_claim c JOIN flash_sale_activity f ON f.id=c.activity_id
                LEFT JOIN `order` o ON o.id=c.order_id
                WHERE c.status='ORDERED' AND (o.id IS NULL OR o.status='CANCELLED')
                """);
        for (var row : rows) {
            LeasedTenantJobs.checkpoint();
            long claimId = ((Number) row.get("id")).longValue();
            long activityId = ((Number) row.get("activity_id")).longValue();
            long productId = ((Number) row.get("product_id")).longValue();
            transactions.executeWithoutResult(tx -> {
                // Lock even soft-deleted products, in the same product -> activity -> claim order.
                jdbc.queryForList("SELECT id FROM product WHERE id=? FOR UPDATE", Long.class, productId);
                jdbc.queryForList("SELECT id FROM flash_sale_activity WHERE id=? FOR UPDATE", Long.class, activityId);
                if (jdbc.update("UPDATE flash_sale_claim SET status='RELEASED' WHERE id=? AND status='ORDERED'", claimId) == 1)
                    jdbc.update("UPDATE flash_sale_activity SET remaining_stock=remaining_stock+1 WHERE id=?", activityId);
            });
        }
    }

    private List<Activity> activities(long productId) {
        return jdbc.query("""
                SELECT f.*,NULL AS product_name FROM flash_sale_activity f WHERE f.product_id=? ORDER BY f.starts_at,f.id
                """, (rs, n) -> activity(rs), productId);
    }

    private ProductState lockProduct(long productId) {
        var rows = jdbc.query("SELECT status AS product_status,flash_sale_auto_status AS auto_status FROM product WHERE id=? AND deleted=0 FOR UPDATE",
                (rs, n) -> product(rs), productId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static ProductState product(ResultSet rs) throws SQLException {
        return new ProductState(rs.getInt("product_status"), rs.getObject("auto_status", Integer.class));
    }

    private Long activityProduct(long id) {
        return jdbc.queryForList("SELECT product_id FROM flash_sale_activity WHERE id=?", Long.class, id).stream()
                .findFirst().orElseThrow(() -> new BusinessException(404, "秒杀活动不存在"));
    }

    private Activity readLockedActivity(long id, long expectedProduct) {
        var rows = jdbc.query("""
                SELECT f.*,p.name AS product_name FROM flash_sale_activity f LEFT JOIN product p ON p.id=f.product_id WHERE f.id=?
                """, (rs, n) -> activity(rs), id);
        if (rows.isEmpty()) throw new BusinessException(404, "秒杀活动不存在");
        Activity activity = rows.get(0);
        if (activity.productId != expectedProduct) throw new BusinessException(409, "秒杀活动已变更，请刷新后重试");
        return activity;
    }

    private boolean hasParticipants(long activityId) {
        return !jdbc.queryForList("SELECT id FROM flash_sale_claim WHERE activity_id=? LIMIT 1", Long.class, activityId).isEmpty();
    }

    private boolean claimed(long activityId, long userId) {
        return !jdbc.queryForList("SELECT id FROM flash_sale_claim WHERE activity_id=? AND user_id=?", Long.class,
                activityId, userId).isEmpty();
    }

    private static boolean purchaseRestricted(List<Activity> activities, ProductState product, LocalDateTime now) {
        return activities.stream().anyMatch(a -> a.sync && a.enabled &&
                (a.pending(now) || (product != null && product.autoStatus != null)));
    }

    private static boolean available(ProductState product, Activity open) {
        return product != null && (product.status == 1 || (open.sync && !product.manual()));
    }

    private static Activity activity(ResultSet rs) throws SQLException {
        long id = rs.getLong("id");
        if (rs.wasNull()) return null;
        return new Activity(id, rs.getLong("product_id"), rs.getString("name"), rs.getString("product_name"),
                rs.getBigDecimal("price"), rs.getInt("total_stock"), rs.getInt("remaining_stock"),
                rs.getObject("starts_at", LocalDateTime.class), rs.getObject("ends_at", LocalDateTime.class),
                rs.getInt("status") == 1, rs.getInt("sync_product_status") == 1,
                rs.getObject("created_at", LocalDateTime.class));
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), SALE_ZONE);
    }

    private static long epoch(LocalDateTime time) { return time.atZone(SALE_ZONE).toInstant().toEpochMilli(); }

    private static Map<String, Object> fields(Activity a, LocalDateTime now) {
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

    private static boolean flag(Map<String, Object> body, String name) { return Boolean.TRUE.equals(body.get(name)); }

    private static Long positiveLong(Object value, String message) {
        try {
            long result = Long.parseLong(String.valueOf(value));
            if (result <= 0) throw new NumberFormatException();
            return result;
        } catch (IllegalArgumentException error) { throw new BusinessException(400, message); }
    }

    private static int integer(Object value, int min, int max, String message) {
        try {
            int result = Integer.parseInt(String.valueOf(value));
            if (result < min || result > max) throw new NumberFormatException();
            return result;
        } catch (IllegalArgumentException error) { throw new BusinessException(400, message); }
    }

    private static BigDecimal decimal(Object value, String message) {
        try {
            BigDecimal result = new BigDecimal(String.valueOf(value)).setScale(2, RoundingMode.UNNECESSARY);
            if (result.signum() <= 0 || result.compareTo(new BigDecimal("1000000")) > 0) throw new NumberFormatException();
            return Money.positive(result);
        } catch (IllegalArgumentException | ArithmeticException error) { throw new BusinessException(400, message); }
    }

    private static LocalDateTime time(Object value, String message) {
        try {
            LocalDateTime parsed = LocalDateTime.parse(String.valueOf(value));
            if (parsed.getNano() != 0) throw new java.time.DateTimeException("seconds precision required");
            return parsed;
        } catch (java.time.DateTimeException error) {
            throw new BusinessException(400, message + "，格式为 yyyy-MM-ddTHH:mm:ss");
        }
    }

    private static String required(Object value, String message, int max) {
        String result = value == null ? "" : String.valueOf(value).trim();
        if (result.isBlank() || result.length() > max) throw new BusinessException(400, message);
        return result;
    }
}
