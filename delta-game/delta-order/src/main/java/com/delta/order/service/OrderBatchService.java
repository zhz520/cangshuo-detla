package com.delta.order.service;

import com.delta.common.enums.OrderStatusEnum;
import com.delta.common.exception.BusinessException;
import com.delta.common.utils.IdGenerator;
import com.delta.order.dto.CreateOrderRequest;
import com.delta.order.dto.OrderQuote;
import com.delta.order.entity.Order;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 跨商品购物车合并报价与原子建单：单事务创建 order_batch 与多笔标准子订单，任一子项失败整批回滚。 */
@Service
@RequiredArgsConstructor
public class OrderBatchService {
    private final OrderPricingService orderPricing;
    private final OrderService orderService;
    private final JdbcTemplate jdbc;

    public record BatchQuoteLine(
            @NotNull @Positive Long productId,
            @Positive Long skuId,
            @Positive Integer quantity,
            @Size(max = 20) List<@NotNull @Positive Long> addonIds,
            @Positive Long designatedPlayerId,
            @Positive Integer playerLevelId) {}

    public record BatchQuoteRequest(
            @NotEmpty @Size(min = 1, max = 20) List<@NotNull @Valid BatchQuoteLine> items) {}

    public record BatchQuoteResponse(
            List<OrderQuote> items,
            BigDecimal totalAmount,
            int totalQuantity) {}

    public record BatchCreateLine(
            @NotNull @Positive Long productId,
            @Positive Long skuId,
            @Positive Integer quantity,
            @Size(max = 20) List<@NotNull @Positive Long> addonIds,
            @Positive Long designatedPlayerId,
            @Positive Integer playerLevelId,
            @Size(max = 2000) String specInfo,
            @Pattern(regexp = "^[a-f0-9]{64}$") String noticeRevision,
            @NotNull @DecimalMin("0.01") @DecimalMax("1000000") @Digits(integer = 7, fraction = 2) BigDecimal expectedAmount,
            @Size(max = 50) Map<String, String> extraFields) {}

    public record CreateBatchRequest(
            @NotEmpty @Size(min = 1, max = 20) List<@NotNull @Valid BatchCreateLine> items,
            @NotNull @DecimalMin("0.01") @DecimalMax("10000000") @Digits(integer = 8, fraction = 2) BigDecimal expectedTotalAmount,
            @Size(max = 120) String preferredTime,
            @Size(max = 2000) String remark) {}

    public record BatchDetail(
            String batchNo,
            BigDecimal totalAmount,
            int itemCount,
            String status,
            String payMethod,
            LocalDateTime payDeadline,
            LocalDateTime paidAt,
            LocalDateTime createdAt,
            List<Order> orders) {}

    public BatchQuoteResponse quote(Long userId, BatchQuoteRequest request) {
        List<OrderQuote> quotes = new ArrayList<>(request.items().size());
        BigDecimal total = BigDecimal.ZERO;
        int totalQty = 0;
        for (BatchQuoteLine line : request.items()) {
            OrderQuote q = orderPricing.quote(
                    line.productId(),
                    line.designatedPlayerId(),
                    line.playerLevelId(),
                    userId,
                    null,
                    line.skuId(),
                    false,
                    line.quantity(),
                    line.addonIds());
            if (q.isFlashSale()) {
                throw new BusinessException(400, "秒杀商品暂不支持合并结算，请单独下单");
            }
            quotes.add(q);
            total = total.add(q.getAmount());
            totalQty += q.getQuantity();
        }
        return new BatchQuoteResponse(quotes, total, totalQty);
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public BatchDetail create(Long userId, CreateBatchRequest request) {
        String batchNo = "B" + IdGenerator.nextOrderNo();
        List<Order> created = new ArrayList<>(request.items().size());
        BigDecimal totalAmount = BigDecimal.ZERO;
        LocalDateTime earliestDeadline = null;
        for (BatchCreateLine line : request.items()) {
            CreateOrderRequest childReq = new CreateOrderRequest();
            childReq.setProductId(line.productId());
            childReq.setSkuId(line.skuId());
            childReq.setQuantity(line.quantity());
            childReq.setAddonIds(line.addonIds());
            childReq.setDesignatedPlayerId(line.designatedPlayerId());
            childReq.setPlayerLevelId(line.playerLevelId());
            childReq.setSpecInfo(line.specInfo());
            childReq.setNoticeRevision(line.noticeRevision());
            childReq.setAmount(line.expectedAmount());
            childReq.setExtraFields(line.extraFields());
            childReq.setPreferredTime(request.preferredTime());
            childReq.setRemark(request.remark());
            Order order = orderService.createBatchChildOrder(userId, childReq, batchNo);
            created.add(order);
            totalAmount = totalAmount.add(order.getAmount());
            if (order.getPayDeadline() != null && (earliestDeadline == null || order.getPayDeadline().isBefore(earliestDeadline))) {
                earliestDeadline = order.getPayDeadline();
            }
        }
        if (totalAmount.compareTo(request.expectedTotalAmount()) != 0) {
            throw new BusinessException(409, "合并结算总金额已变化，请核对最新金额后重新提交");
        }
        LocalDateTime now = LocalDateTime.now();
        jdbc.update(
                "INSERT INTO order_batch(batch_no,user_id,total_amount,item_count,status,pay_deadline,created_at,updated_at) " +
                        "VALUES(?,?,?,?,?,?,?,?)",
                batchNo, userId, totalAmount, created.size(), OrderStatusEnum.PENDING_PAYMENT.name(), earliestDeadline, now, now);
        return new BatchDetail(batchNo, totalAmount, created.size(), OrderStatusEnum.PENDING_PAYMENT.name(),
                null, earliestDeadline, null, now, created);
    }

    public BatchDetail detail(String batchNo, Long userId) {
        if (batchNo == null || !batchNo.matches("^[A-Za-z0-9_-]{8,64}$")) {
            throw new BusinessException(404, "合单批次不存在");
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT batch_no,user_id,total_amount,item_count,status,pay_method,pay_deadline,paid_at,created_at " +
                        "FROM order_batch WHERE batch_no=? LIMIT 1",
                batchNo);
        if (rows.isEmpty()) throw new BusinessException(404, "合单批次不存在");
        Map<String, Object> row = rows.get(0);
        Long ownerId = ((Number) row.get("user_id")).longValue();
        if (!userId.equals(ownerId)) throw new BusinessException(404, "合单批次不存在");
        List<Long> orderIds = jdbc.queryForList(
                "SELECT id FROM `order` WHERE batch_no=? AND user_id=? ORDER BY id ASC",
                Long.class, batchNo, userId);
        List<Order> orders = orderIds.isEmpty() ? List.of() : orderService.listByIds(orderIds);
        if (!orders.isEmpty()) {
            orderService.enrichOrderMetadata(orders);
            orders.sort(java.util.Comparator.comparingLong(Order::getId));
        }
        String storedStatus = String.valueOf(row.get("status"));
        String liveStatus = computeLiveStatus(storedStatus, orders);
        return new BatchDetail(
                String.valueOf(row.get("batch_no")),
                (BigDecimal) row.get("total_amount"),
                ((Number) row.get("item_count")).intValue(),
                liveStatus,
                row.get("pay_method") == null ? null : String.valueOf(row.get("pay_method")),
                toDateTime(row.get("pay_deadline")),
                toDateTime(row.get("paid_at")),
                toDateTime(row.get("created_at")),
                orders);
    }

    private static String computeLiveStatus(String storedStatus, List<Order> orders) {
        if (orders.isEmpty()) return storedStatus;
        boolean allPending = orders.stream().allMatch(o -> OrderStatusEnum.PENDING_PAYMENT.name().equals(o.getStatus()));
        if (allPending) return OrderStatusEnum.PENDING_PAYMENT.name();
        boolean allCancelled = orders.stream().allMatch(o -> OrderStatusEnum.CANCELLED.name().equals(o.getStatus()));
        if (allCancelled) return OrderStatusEnum.CANCELLED.name();
        boolean incomplete = orders.stream().anyMatch(o -> OrderStatusEnum.PENDING_PAYMENT.name().equals(o.getStatus())
                || OrderStatusEnum.CANCELLED.name().equals(o.getStatus()));
        return incomplete ? "PARTIAL" : OrderStatusEnum.PAID.name();
    }

    private static LocalDateTime toDateTime(Object value) {
        if (value == null) return null;
        if (value instanceof LocalDateTime dt) return dt;
        if (value instanceof Timestamp ts) return ts.toLocalDateTime();
        return null;
    }
}
