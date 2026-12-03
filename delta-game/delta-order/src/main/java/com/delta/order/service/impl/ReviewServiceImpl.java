package com.delta.order.service.impl;

import com.delta.common.file.service.PublicImageEvents;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.delta.common.customer.BuyerPrivacy;
import com.delta.common.exception.BusinessException;
import com.delta.common.membership.CustomerMembershipQuery;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantRegistry;
import com.delta.common.utils.ImageListUtils;
import com.delta.order.dto.AdminReviewFilter;
import com.delta.order.dto.AdminReviewReference;
import com.delta.order.dto.AdminReviewWriteRequest;
import com.delta.order.dto.PublicReview;
import com.delta.order.dto.PublicReviewRow;
import com.delta.order.dto.ReviewView;
import com.delta.order.entity.Review;
import com.delta.order.mapper.ReviewMapper;
import com.delta.order.service.ReviewMedia;
import com.delta.order.service.ReviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.SortedSet;
import java.util.TreeSet;

@Service
@RequiredArgsConstructor
public class ReviewServiceImpl extends ServiceImpl<ReviewMapper, Review> implements ReviewService {
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher mediaEvents;

    private final TenantRegistry tenants;
    private final CustomerMembershipQuery memberships;

    @Override
    @Transactional(readOnly = true)
    public Page<PublicReview> publicReviews(Long playerId, Long productId, int pageNum, int pageSize) {
        requireCurrentTenant();
        var page = baseMapper.selectPublic(reviewPage(pageNum, pageSize), playerId, productId);
        var tiers = memberships.find(page.getRecords().stream()
                .filter(ReviewServiceImpl::isPublic).map(PublicReviewRow::publicUserId).filter(Objects::nonNull).toList());
        String logo = page.getRecords().isEmpty() ? null : present(baseMapper.siteLogo());
        Page<PublicReview> result = new Page<>(page.getCurrent(), page.getSize(), page.getTotal());
        result.setRecords(page.getRecords().stream().map(row -> {
            boolean anonymous = !isPublic(row);
            Long id = anonymous ? null : row.publicUserId();
            var tier = id == null ? null : tiers.get(id);
            String nickname = anonymous ? "匿名用户" : present(BuyerPrivacy.maskPhone(row.userNickname()));
            String avatar = anonymous ? null : BuyerPrivacy.publicAvatar(row.userAvatar());
            return new PublicReview(row.id().toString(), row.rating(), BuyerPrivacy.maskPhone(row.content()),
                    anonymous ? null : row.images(),
                    anonymous || row.createdAt() == null ? null : row.createdAt().toLocalDate().toString(),
                    anonymous, id == null ? null : id.toString(),
                    nickname == null ? "用户" : nickname, avatar == null ? logo : avatar,
                    tier == null ? null : tier.forPublic(), row.productName());
        }).toList());
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public Page<ReviewView> adminReviews(AdminReviewFilter filter, int pageNum, int pageSize) {
        requireStaff();
        if ((filter.rating() != null && (filter.rating() < 1 || filter.rating() > 5))
                || (filter.startTime() != null && filter.endTime() != null && filter.startTime().isAfter(filter.endTime()))) {
            throw new BusinessException(400, "评价筛选条件无效");
        }
        String keyword = queryKeyword(filter.keyword());
        var page = baseMapper.selectViews(reviewPage(pageNum, pageSize), filter, keyword);
        var tiers = memberships.find(page.getRecords().stream().map(ReviewView::getUserId).filter(Objects::nonNull).toList());
        for (ReviewView row : page.getRecords()) {
            row.setUserNickname(BuyerPrivacy.maskPhone(row.getUserNickname()));
            row.setUserAvatar(BuyerPrivacy.publicAvatar(row.getUserAvatar()));
            var tier = row.getUserId() == null ? null : tiers.get(row.getUserId());
            row.setCustomerMembership(tier == null ? null : tier.forPublic());
        }
        return page;
    }

    @Override
    @Transactional(readOnly = true)
    public Page<Review> myReviews(int pageNum, int pageSize) {
        requireCurrentTenant();
        if (!"USER".equals(SecurityUtils.getUserType())) throw new BusinessException(403, "仅下单用户可以查询");
        return page(reviewPage(pageNum, pageSize), new LambdaQueryWrapper<Review>()
                .eq(Review::getUserId, SecurityUtils.getUserId())
                .gt(Review::getOrderId, 0)
                .orderByDesc(Review::getCreatedAt));
    }

    @Override
    @Transactional(readOnly = true)
    public List<AdminReviewReference> adminReferences(String kind, String keyword) {
        requireStaff();
        String escaped = queryKeyword(keyword);
        Long id = null;
        String input = present(keyword);
        if (input != null && input.matches("[0-9]{1,19}")) {
            try { id = Long.valueOf(input); } catch (NumberFormatException ignored) { /* not a valid ID */ }
        }
        var rows = switch (kind) {
            case "product" -> baseMapper.productReferences(escaped, id);
            case "player" -> baseMapper.playerReferences(escaped, id);
            case "user" -> baseMapper.userReferences(escaped, id);
            default -> throw new BusinessException(400, "评价关联类型无效");
        };
        return rows.stream().map(row -> new AdminReviewReference(Long.toString(row.id()),
                BuyerPrivacy.maskPhone(row.name()))).toList();
    }

    private static String queryKeyword(String value) {
        String keyword = present(value);
        if (keyword == null) return null;
        if (keyword.length() > 100) throw new BusinessException(400, "关键词过长");
        return "%" + keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hasOrderReview(Long orderId) {
        requireCurrentTenant();
        return count(new LambdaQueryWrapper<Review>().eq(Review::getOrderId, orderId)) != 0;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void saveCustomerReview(Review review) {
        requireCurrentTenant();
        // Submission owns a READ COMMITTED transaction and has already locked the real order.
        var scope = new RatingScope();
        scope.include(review.getProductId(), review.getPlayerId());
        lockParents(scope, null, null);
        persist(review);
        refresh(scope);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void createAdminReview(AdminReviewWriteRequest request) {
        var staff = requireStaff();
        Review review = new Review();
        review.setOrderId(-IdWorker.getId());
        apply(review, request);
        var scope = new RatingScope();
        scope.include(review.getProductId(), review.getPlayerId());
        lockParents(scope, review.getProductId(), review.getPlayerId());
        persist(review);
        refresh(scope);
        audit(staff, "新增评价", review.getId());
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void updateAdminReview(Long id, AdminReviewWriteRequest request) {
        var staff = requireStaff();
        Review review = lockReview(id);
        var before = PublicImageEvents.fields(review.getImages());
        var scope = new RatingScope();
        scope.include(review.getProductId(), review.getPlayerId());
        apply(review, request);
        scope.include(review.getProductId(), review.getPlayerId());
        lockParents(scope, review.getProductId(), review.getPlayerId());
        if (!update(new LambdaUpdateWrapper<Review>().eq(Review::getId, id)
                .set(Review::getUserId, review.getUserId())
                .set(Review::getProductId, review.getProductId())
                .set(Review::getPlayerId, review.getPlayerId())
                .set(Review::getRating, review.getRating())
                .set(Review::getContent, review.getContent())
                .set(Review::getImages, review.getImages())
                .set(Review::getDisplayNickname, review.getDisplayNickname())
                .set(Review::getAnonymous, review.getAnonymous())
                .set(Review::getCreatedAt, review.getCreatedAt()))) {
            throw new IllegalStateException("Could not update review");
        }
        if (review.getAnonymous() == 1) baseMapper.revokeLegacyAuthorReceipt(id);
        refresh(scope);
        audit(staff, "编辑评价", id);
        PublicImageEvents.detached(mediaEvents, before, PublicImageEvents.fields(review.getImages()));
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteAdminReviews(List<Long> ids) {
        var staff = requireStaff();
        var scope = new RatingScope();
        var ordered = ids.stream().distinct().sorted().toList();
        var rows = new ArrayList<Review>(ordered.size());
        for (Long id : ordered) rows.add(lockReview(id));
        for (Review row : rows) scope.include(row.getProductId(), row.getPlayerId());
        lockParents(scope, null, null);
        for (Long id : ordered) {
            if (!removeById(id)) throw new IllegalStateException("Could not delete review");
            audit(staff, "删除评价", id);
        }
        refresh(scope);
        PublicImageEvents.detached(mediaEvents, rows.stream()
                .flatMap(row -> PublicImageEvents.fields(row.getImages()).stream()).toList(), List.of());
    }

    private void apply(Review review, AdminReviewWriteRequest request) {
        Long userId = request.userId();
        if (review.getOrderId() > 0) {
            if (!Objects.equals(userId, review.getUserId())) {
                throw new BusinessException(400, "订单评价不能更换关联客户");
            }
        } else {
            if (userId != null && baseMapper.findCustomer(userId) == null) {
                throw new BusinessException(404, "客户不存在");
            }
            review.setUserId(userId == null ? 0L : userId);
        }
        String content = present(request.content());
        if (content == null) throw new BusinessException(400, "请输入评价内容");
        review.setProductId(request.productId());
        review.setPlayerId(request.playerId());
        String displayNickname = present(request.displayNickname());
        if (review.getOrderId() < 0 && userId == null && displayNickname == null) {
            throw new BusinessException(400, "请关联客户或填写展示昵称");
        }
        review.setDisplayNickname(displayNickname);
        review.setRating(request.rating());
        review.setContent(content);
        // Preserve already stored historical media unless it is explicitly changed.
        if (!Objects.equals(ImageListUtils.normalize(review.getImages()), ImageListUtils.normalize(request.images()))) {
            review.setImages(ReviewMedia.normalize(request.images()));
        }
        review.setAnonymous(Boolean.TRUE.equals(request.anonymous()) ? 1 : 0);
        if (request.createdAt() != null) {
            review.setCreatedAt(request.createdAt().withNano(0));
        } else if (review.getCreatedAt() == null) {
            review.setCreatedAt(LocalDateTime.now().withNano(0));
        }
    }

    private void requireCurrentTenant() {
        // On the standalone line there is no tenant context; shared requests must not fall back.
        if (tenants.isSharedEnabled()) TenantContext.requireId();
    }

    private Staff requireStaff() {
        requireCurrentTenant();
        String type = SecurityUtils.getUserType();
        if (!"ADMIN".equals(type) && !"CS".equals(type)) throw new BusinessException(403, "无权管理评价");
        if (tenants.isSharedEnabled() && !TenantContext.requireId().equals(SecurityUtils.getLoginUser().get("tenantId"))) {
            throw new BusinessException(403, "无权管理当前租户评价");
        }
        return new Staff(type, SecurityUtils.getUserId());
    }

    private void audit(Staff actor, String action, long reviewId) {
        if (baseMapper.recordStaffAction(action, actor.type(), actor.id(), reviewId) != 1) {
            throw new IllegalStateException("Could not persist review operation log");
        }
    }

    private Review lockReview(Long id) {
        Review review = getOne(new LambdaQueryWrapper<Review>().eq(Review::getId, id).last("FOR UPDATE"));
        if (review == null) throw new BusinessException(404, "评价不存在或已删除");
        return review;
    }

    private void persist(Review review) {
        if (!save(review)) throw new IllegalStateException("Could not persist review");
    }

    /**
     * All review writers lock product rows first, then player rows, each by sorted ID, before any
     * review write. READ COMMITTED lets the subsequent aggregate see the previous lock holder's
     * committed review and avoids locking other review rows while computing an aggregate.
     */
    private void lockParents(RatingScope scope, Long requiredProduct, Long requiredPlayer) {
        for (long id : scope.products) {
            Integer deleted = baseMapper.lockProduct(id);
            if (Objects.equals(id, requiredProduct) && !Integer.valueOf(0).equals(deleted)) {
                throw new BusinessException(404, "商品不存在");
            }
        }
        for (long id : scope.players) {
            Integer deleted = baseMapper.lockPlayer(id);
            if (Objects.equals(id, requiredPlayer) && !Integer.valueOf(0).equals(deleted)) {
                throw new BusinessException(404, "打手不存在");
            }
        }
    }

    private void refresh(RatingScope scope) {
        for (long id : scope.products) baseMapper.writeProductStats(id, baseMapper.productStats(id));
        for (long id : scope.players) baseMapper.writePlayerStats(id, baseMapper.playerStats(id));
    }

    private static boolean isPublic(PublicReviewRow row) {
        return Integer.valueOf(0).equals(row.anonymous());
    }

    private static String present(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static <T> Page<T> reviewPage(int pageNum, int pageSize) {
        return new Page<>(Math.max(1, pageNum), Math.min(50, Math.max(1, pageSize)));
    }

    private static final class RatingScope {
        final SortedSet<Long> products = new TreeSet<>();
        final SortedSet<Long> players = new TreeSet<>();

        void include(Long product, Long player) {
            if (product != null) products.add(product);
            if (player != null) players.add(player);
        }
    }

    private record Staff(String type, long id) {}
}
