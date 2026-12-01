package com.delta.order.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.domain.R;
import com.delta.common.enums.OrderStatusEnum;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.common.utils.ImageListUtils;
import com.delta.order.entity.Order;
import com.delta.order.entity.Review;
import com.delta.order.dto.ReviewCreateRequest;
import org.springframework.transaction.annotation.Transactional;
import com.delta.common.event.BusinessEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.LocalDateTime;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ReviewSubmissionService {
    private final ReviewService reviewService;
    private final OrderService orderService;
    private final ApplicationEventPublisher eventPublisher;
    private final com.delta.common.security.service.RateLimitService limits;
    private final JdbcTemplate jdbc;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.delta.common.moderation.TextModerationService moderation;

    @Transactional(rollbackFor = Exception.class)
    public R<Void> add(ReviewCreateRequest request) {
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
        if (order == null || !order.getUserId().equals(userId)) return R.fail(404, "订单不存在");
        if (!OrderStatusEnum.CONFIRMED.name().equals(order.getStatus())) {
            return R.fail("订单状态不允许评价");
        }

        // 2. 检查是否已评价
        long existCount = reviewService.count(new LambdaQueryWrapper<Review>()
                .eq(Review::getOrderId, review.getOrderId())
                .eq(Review::getUserId, userId));
        if (existCount > 0) return R.fail("已评价，不可重复");

        // 3. 简单敏感词过滤
        review.setContent(filterSensitiveWords(review.getContent()));

        review.setPlayerId(order.getPlayerId());
        review.setProductId(order.getProductId());
        review.setImages(ImageListUtils.normalizeLocal(review.getImages(), 9));
        review.setCreatedAt(LocalDateTime.now().withNano(0));
        if (!reviewService.save(review)) throw new IllegalStateException("Could not persist review");
        boolean publicAuthor = Boolean.FALSE.equals(request.anonymous());
        if (publicAuthor && (review.getId() == null
                || jdbc.update(ReviewAuthorConsent.RECORD_SQL, userId, review.getId(), review.getCreatedAt()) != 1))
            throw new IllegalStateException("Could not persist review author consent");

        // 4. 更新订单状态→REVIEWED
        orderService.markReviewed(order.getId());

        // 5. 更新商品评价数和平均评分
        reviewService.refreshRatings(order.getProductId(), order.getPlayerId());

        // 6. 更新主接打手平均评分
        if (order.getPlayerId() != null) {
            // 7. 通知主接打手收到新评价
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
