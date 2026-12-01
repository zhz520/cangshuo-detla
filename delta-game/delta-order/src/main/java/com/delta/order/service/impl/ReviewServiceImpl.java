package com.delta.order.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.customer.BuyerPrivacy;
import com.delta.common.membership.CustomerMembershipQuery;
import com.delta.order.dto.PublicReview;
import com.delta.order.dto.PublicReviewRow;
import com.delta.order.entity.Review;
import com.delta.order.mapper.ReviewMapper;
import com.delta.order.service.ReviewService;
import org.springframework.stereotype.Service;
import com.delta.common.mapper.CrossModuleMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ReviewServiceImpl extends ServiceImpl<ReviewMapper, Review> implements ReviewService {
    private final CrossModuleMapper crossModuleMapper;
    private final CustomerMembershipQuery memberships;

    @Override
    @Transactional(readOnly = true)
    public Page<PublicReview> publicReviews(Long playerId, Long productId, int pageNum, int pageSize) {
        var page = baseMapper.selectPublic(new Page<>(Math.max(1, pageNum), Math.min(50, Math.max(1, pageSize))),
                playerId, productId);
        var tiers = memberships.find(page.getRecords().stream().map(PublicReviewRow::publicUserId).toList());
        Page<PublicReview> result = new Page<>(page.getCurrent(), page.getSize(), page.getTotal());
        result.setRecords(page.getRecords().stream().map(row -> {
            Long id = row.publicUserId();
            var tier = id == null ? null : tiers.get(id);
            return new PublicReview(row.id().toString(), row.rating(), BuyerPrivacy.maskPhone(row.content()),
                    id == null ? null : row.images(),
                    id == null || row.createdAt() == null ? null : row.createdAt().toLocalDate().toString(),
                    id == null, id == null ? null : id.toString(),
                    id == null ? "匿名用户" : BuyerPrivacy.maskPhone(row.userNickname()),
                    id == null ? null : BuyerPrivacy.publicAvatar(row.userAvatar()),
                    tier == null ? null : tier.forPublic(), row.productName());
        }).toList());
        return result;
    }

    @Override
    public void refreshRatings(Long productId, Long playerId) {
        if (productId != null) baseMapper.refreshProductRating(productId);
        if (playerId != null) crossModuleMapper.updatePlayerAvgRating(playerId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteAndRefreshRatings(Long id) {
        Review review = getById(id);
        if (review == null || !removeById(id)) return false;
        refreshRatings(review.getProductId(), review.getPlayerId());
        return true;
    }
}
