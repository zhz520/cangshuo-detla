package com.delta.order.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.domain.R;
import com.delta.common.enums.OrderStatusEnum;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantRegistry;
import com.delta.order.entity.Order;
import com.delta.order.entity.Review;
import com.delta.order.dto.ReviewCreateRequest;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import com.delta.common.event.BusinessEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import java.util.Objects;
import java.time.LocalDateTime;
import org.springframework.stereotype.Service;

/** 处理买家提交的一次履约评价；在建评价前核对订单归属、履约资格和展示约束。 */
@Service
@RequiredArgsConstructor
public class ReviewSubmissionService {
    private final ReviewService reviewService;
    private final OrderService orderService;
    private final ApplicationEventPublisher eventPublisher;
    private final com.delta.common.security.service.RateLimitService limits;
    private final TenantRegistry tenants;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.delta.common.moderation.TextModerationService moderation;

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public R<Void> add(ReviewCreateRequest request) {
        if (tenants.isSharedEnabled()) TenantContext.requireId();
        Review review = new Review();
        review.setOrderId(request.orderId());
        review.setRating(request.rating());
        review.setContent(request.content().trim());
        review.setImages(request.images());
        Long userId = SecurityUtils.getUserId();
        limits.check("review-create:"+userId,10,3600);
        if (!"USER".equals(SecurityUtils.getUserType())) return R.fail(403, "仅下单用户可以评价");
        review.setUserId(userId);

        // 1. 订单状态校验：必须是CONFIRMED状态
        Order order = orderService.getOne(new LambdaQueryWrapper<Order>()
                .eq(Order::getId, review.getOrderId()).last("FOR UPDATE"));
        if (order == null || !Objects.equals(order.getUserId(), userId)) return R.fail(404, "订单不存在");
        if (!OrderStatusEnum.CONFIRMED.name().equals(order.getStatus())) {
            return R.fail("订单状态不允许评价");
        }

        // 2. 检查是否已评价
        if (reviewService.hasOrderReview(review.getOrderId())) return R.fail("已评价，不可重复");

        // 3. 简单敏感词过滤
        review.setContent(filterSensitiveWords(review.getContent()));

        review.setPlayerId(order.getPlayerId());
        review.setProductId(order.getProductId());
        review.setImages(ReviewMedia.normalize(review.getImages()));
        review.setCreatedAt(LocalDateTime.now().withNano(0));
        boolean publicAuthor = !Boolean.TRUE.equals(request.anonymous());
        review.setAnonymous(publicAuthor ? 0 : 1);
        reviewService.saveCustomerReview(review);

        // 4. 更新订单状态→REVIEWED
        orderService.markReviewed(order.getId());

        // 匿名通知不附带订单标识或评分。
        if (order.getPlayerId() != null) {
            eventPublisher.publishEvent(new BusinessEvent(this, "NEW_REVIEW",
                    "PLAYER", order.getPlayerId(), publicAuthor ? order.getId() : null,
                    publicAuthor ? "您收到一条新评价，评分: " + review.getRating() : "您收到一条新评价"));
        }

        return R.ok();
    }

    private String filterSensitiveWords(String content) {
        if (content == null) return null;
        if (moderation != null) {
            return moderation.mask(content);
        }
        String[] sensitiveWords = {"开挂", "外挂", "代练骗子"};
        for (String word : sensitiveWords) {
            content = content.replace(word, "***");
        }
        return content;
    }
}
