package com.delta.order.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.order.dto.AdminReviewFilter;
import com.delta.order.dto.AdminReviewReference;
import com.delta.order.dto.AdminReviewWriteRequest;
import com.delta.order.dto.PublicReview;
import com.delta.order.dto.ReviewView;
import com.delta.order.entity.Review;

import java.util.List;

public interface ReviewService {
    Page<Review> myReviews(int pageNum, int pageSize);
    boolean hasOrderReview(Long orderId);
    void saveCustomerReview(Review review);
    Page<PublicReview> publicReviews(Long playerId, Long productId, int pageNum, int pageSize);
    Page<ReviewView> adminReviews(AdminReviewFilter filter, int pageNum, int pageSize);
    List<AdminReviewReference> adminReferences(String kind, String keyword);
    void createAdminReview(AdminReviewWriteRequest request);
    void updateAdminReview(Long id, AdminReviewWriteRequest request);
    void deleteAdminReviews(List<Long> ids);
}
