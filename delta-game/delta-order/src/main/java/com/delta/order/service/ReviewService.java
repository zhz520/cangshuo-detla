package com.delta.order.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.delta.order.entity.Review;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.order.dto.PublicReview;

public interface ReviewService extends IService<Review> {
    void refreshRatings(Long productId, Long playerId);
    boolean deleteAndRefreshRatings(Long id);
    Page<PublicReview> publicReviews(Long playerId, Long productId, int pageNum, int pageSize);
}
