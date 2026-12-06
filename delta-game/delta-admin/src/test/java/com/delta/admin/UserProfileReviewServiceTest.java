package com.delta.admin;

import com.delta.common.exception.BusinessException;
import com.delta.common.moderation.TextModerationService;
import com.delta.user.dto.UserProfileUpdateRequest;
import com.delta.user.service.UserProfileReviewService;
import com.delta.user.service.UserProfileService;
import com.delta.user.service.WalletService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserProfileReviewServiceTest {
    private JdbcTemplate jdbc;
    private TextModerationService moderation;
    private UserProfileReviewService reviews;
    private UserProfileService profiles;

    @BeforeEach
    void setup() {
        var ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:profile-review-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE `user`(id BIGINT PRIMARY KEY,nickname VARCHAR(64),avatar VARCHAR(500),phone VARCHAR(32),bio VARCHAR(160),public_show_reviews INT DEFAULT 1,public_show_follows INT DEFAULT 1,status INT DEFAULT 1,deleted INT DEFAULT 0,is_guest INT DEFAULT 0)");
        jdbc.execute("CREATE TABLE admin(id BIGINT PRIMARY KEY,username VARCHAR(64),nickname VARCHAR(64))");
        jdbc.execute("CREATE TABLE user_profile_review(id BIGINT AUTO_INCREMENT PRIMARY KEY,user_id BIGINT NOT NULL,current_nickname VARCHAR(64),current_avatar VARCHAR(500),requested_nickname VARCHAR(64),requested_avatar VARCHAR(500),status VARCHAR(20) NOT NULL DEFAULT 'PENDING',reviewer_id BIGINT,reviewer_role VARCHAR(20),review_note VARCHAR(255),created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,reviewed_at TIMESTAMP,updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO `user`(id,nickname,avatar,phone) VALUES(10,'原昵称','/file/2026/01/01/old.png','13900001234')");
        jdbc.update("INSERT INTO admin(id,username,nickname) VALUES(2,'cs1','客服小陈'),(1,'admin','管理员')");

        moderation = mock(TextModerationService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<TextModerationService> modProvider = mock(ObjectProvider.class);
        when(modProvider.getIfAvailable()).thenReturn(moderation);
        reviews = new UserProfileReviewService(jdbc, modProvider);
        @SuppressWarnings("unchecked")
        ObjectProvider<UserProfileReviewService> reviewProvider = mock(ObjectProvider.class);
        when(reviewProvider.getIfAvailable()).thenReturn(reviews);
        profiles = new UserProfileService(jdbc, mock(WalletService.class), modProvider, reviewProvider);
    }

    @Test
    void nicknameAndAvatarRequireReviewWhileBioAppliesImmediatelyAndCsCanApprove() {
        profiles.update(10L, new UserProfileUpdateRequest("新昵称", "/file/2026/01/02/new.png", "新签名", false, true));

        var profile = profiles.find(10L);
        assertThat(profile.getNickname()).isEqualTo("原昵称");
        assertThat(profile.getAvatar()).isEqualTo("/file/2026/01/01/old.png");
        assertThat(profile.getBio()).isEqualTo("新签名");
        assertThat(profile.isPublicShowReviews()).isFalse();
        assertThat(profile.getProfileReview()).isNotNull();
        assertThat(profile.getProfileReview().getStatus()).isEqualTo("PENDING");
        assertThat(profile.getProfileReview().getRequestedNickname()).isEqualTo("新昵称");
        assertThat(profile.getProfileReview().getRequestedAvatar()).isEqualTo("/file/2026/01/02/new.png");

        // Updating a proposal must invalidate the decision target already open on staff screens.
        profiles.update(10L, new UserProfileUpdateRequest("再改昵称", null, null, null, null));
        assertThatThrownBy(() -> reviews.review(profile.getProfileReview().getId(), true, "", 2L, "CS"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(409));
        var list = reviews.list("PENDING", null, 1, 20);
        assertThat(list.get("pendingCount")).isEqualTo(1L);
        @SuppressWarnings("unchecked")
        var records = (List<com.delta.user.dto.UserProfileReviewVO>) list.get("records");
        assertThat(records).hasSize(1);
        assertThat(records.get(0).getPhone()).isEqualTo("139****1234");
        assertThat(records.get(0).getRequestedNickname()).isEqualTo("再改昵称");
        assertThat(records.get(0).getRequestedAvatar()).isEqualTo("/file/2026/01/02/new.png");

        // Customer service approves -> updates live user profile and blocks repeat review.
        long reviewId = records.get(0).getId();
        reviews.review(reviewId, true, "核验通过", 2L, "CS");
        var approved = profiles.find(10L);
        assertThat(approved.getNickname()).isEqualTo("再改昵称");
        assertThat(approved.getAvatar()).isEqualTo("/file/2026/01/02/new.png");
        assertThat(approved.getProfileReview()).isNull();

        assertThatThrownBy(() -> reviews.review(reviewId, false, "重复", 1L, "ADMIN"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(409));
    }

    @Test
    void rejectionPreservesOriginalProfileAndUserCanWithdrawPendingReview() {
        profiles.update(10L, new UserProfileUpdateRequest("违规擦边", null, null, null, null));
        long reviewId = profiles.find(10L).getProfileReview().getId();

        jdbc.update("UPDATE `user` SET avatar=NULL WHERE id=10");
        reviews.review(reviewId, false, "昵称不符合社区规范", 1L, "ADMIN");
        var afterReject = profiles.find(10L);
        assertThat(afterReject.getNickname()).isEqualTo("原昵称");
        assertThat(afterReject.getProfileReview()).isNotNull();
        assertThat(afterReject.getProfileReview().getStatus()).isEqualTo("REJECTED");
        assertThat(afterReject.getProfileReview().getReviewNote()).isEqualTo("昵称不符合社区规范");

        profiles.update(10L, new UserProfileUpdateRequest(null, "/file/2026/01/03/a.png", null, null, null));
        assertThat(profiles.find(10L).getProfileReview().getStatus()).isEqualTo("PENDING");
        reviews.cancelPending(10L);
        assertThat(reviews.list("PENDING", null, 1, 20).get("pendingCount")).isEqualTo(0L);
    }

    @Test
    void rejectsUnsafeAvatarPathsAndSensitiveWordsOnApproval() {
        for (String bad : List.of("/file/.private/a.png", "/file/../other.png", "/file/a.png?x=1", "https://evil.test/a.png")) {
            assertThatThrownBy(() -> profiles.update(10L, new UserProfileUpdateRequest(null, bad, null, null, null)))
                    .isInstanceOf(BusinessException.class);
        }
        profiles.update(10L, new UserProfileUpdateRequest("事后命中词", null, null, null, null));
        long reviewId = profiles.find(10L).getProfileReview().getId();
        when(moderation.containsSensitiveWord("事后命中词")).thenReturn(true);
        assertThatThrownBy(() -> reviews.review(reviewId, true, "", 2L, "CS"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getMessage()).contains("敏感词"));
    }
}
