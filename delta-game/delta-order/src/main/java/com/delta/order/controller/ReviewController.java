package com.delta.order.controller;

import com.delta.order.service.ReviewSubmissionService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.order.entity.Review;
import com.delta.order.dto.ReviewCreateRequest;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import com.delta.order.service.ReviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.*;

@RestController
@Import(ReviewSubmissionService.class)
@RequestMapping("/order/review")
@RequiredArgsConstructor
public class ReviewController {
    private final ReviewSubmissionService submissions;
    private final ReviewService reviewService;

    @PostMapping
    @PreAuthorize("hasRole('USER')")
    public R<Void> add(@Valid @RequestBody ReviewCreateRequest request) {
        return submissions.add(request);
    }

    @GetMapping("/my")
    public R<Page<Review>> myReviews(PageQuery query) {
        Long userId = SecurityUtils.getUserId();
        return R.ok(reviewService.page(new Page<>(query.getPageNum(), query.getPageSize()),
                new LambdaQueryWrapper<Review>().eq(Review::getUserId, userId)
                        .orderByDesc(Review::getCreatedAt)));
    }

    @GetMapping("/product/{productId}")
    public R<Page<Review>> byProduct(@PathVariable Long productId, PageQuery query) {
        return R.ok(reviewService.page(new Page<>(query.getPageNum(), query.getPageSize()),
                new LambdaQueryWrapper<Review>().eq(Review::getProductId, productId)
                        .orderByDesc(Review::getCreatedAt)));
    }

    @GetMapping("/player/{playerId}")
    public R<Page<Review>> byPlayer(@PathVariable Long playerId, PageQuery query) {
        return R.ok(reviewService.page(new Page<>(query.getPageNum(), query.getPageSize()),
                new LambdaQueryWrapper<Review>().eq(Review::getPlayerId, playerId)
                        .orderByDesc(Review::getCreatedAt)));
    }
}
