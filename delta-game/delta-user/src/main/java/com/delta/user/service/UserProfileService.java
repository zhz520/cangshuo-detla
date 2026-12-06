package com.delta.user.service;

import com.delta.common.exception.BusinessException;
import com.delta.common.moderation.TextModerationService;
import com.delta.user.dto.UserProfileUpdateRequest;
import com.delta.user.dto.UserProfileVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class UserProfileService {
    private final JdbcTemplate jdbc;
    private final WalletService wallets;
    private final ObjectProvider<TextModerationService> moderation;
    private final ObjectProvider<UserProfileReviewService> reviews;

    public UserProfileVO find(long id) {
        var users = jdbc.query("""
                SELECT id,nickname,avatar,phone,bio,public_show_reviews,public_show_follows
                FROM `user` WHERE id=? AND deleted=0 AND status=1 AND is_guest=0
                """, (rs, i) -> {
            var profile = new UserProfileVO();
            profile.setId(rs.getLong("id"));
            profile.setNickname(rs.getString("nickname"));
            profile.setAvatar(rs.getString("avatar"));
            profile.setPhone(rs.getString("phone"));
            profile.setBio(rs.getString("bio"));
            profile.setPublicShowReviews(rs.getInt("public_show_reviews") == 1);
            profile.setPublicShowFollows(rs.getInt("public_show_follows") == 1);
            return profile;
        }, id);
        if (users.isEmpty()) throw new BusinessException(404, "账号不可用");
        var profile = users.get(0);
        var wallet = wallets.getByUserId(id);
        profile.setBalance(wallet == null ? BigDecimal.ZERO : wallet.getBalance());
        var reviewService = reviews.getIfAvailable();
        if (reviewService != null) {
            profile.setProfileReview(reviewService.latestForUser(id));
        }
        return profile;
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(long id, UserProfileUpdateRequest request) {
        String nickname = request.nickname() == null ? null : request.nickname().trim();
        String avatar = request.avatar() == null ? null : request.avatar().trim();
        String bio = request.bio() == null ? null : request.bio().replaceAll("(?U)\\s+", " ").strip();
        if (nickname != null && (nickname.isBlank() || nickname.length() > 64))
            throw new BusinessException(400, "昵称长度不符合要求");
        if (bio != null && bio.codePointCount(0, bio.length()) > 160)
            throw new BusinessException(400, "个性签名不能超过160字");
        var filter = moderation.getIfAvailable();
        if (filter != null && ((nickname != null && filter.containsSensitiveWord(nickname))
                || (bio != null && !bio.isEmpty() && filter.containsSensitiveWord(bio))))
            throw new BusinessException(400, "昵称或签名包含违规内容，请修改后重试");
        if (avatar != null && !isSafeAvatarPath(avatar))
            throw new BusinessException(400, "头像地址无效");

        var currentRows = jdbc.query(
                "SELECT nickname,avatar FROM `user` WHERE id=? AND deleted=0 AND status=1 AND is_guest=0 FOR UPDATE",
                (rs, i) -> new String[]{rs.getString("nickname"), rs.getString("avatar")}, id);
        if (currentRows.isEmpty()) throw new BusinessException(404, "账号不可用");
        String currentNickname = currentRows.get(0)[0];
        String currentAvatar = currentRows.get(0)[1];

        // Update only submitted non-moderated fields directly; nickname & avatar require CS/Admin approval.
        List<String> fields = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        if (bio != null) { fields.add("bio=?"); values.add(bio.isEmpty() ? null : bio); }
        if (request.publicShowReviews() != null) { fields.add("public_show_reviews=?"); values.add(request.publicShowReviews()); }
        if (request.publicShowFollows() != null) { fields.add("public_show_follows=?"); values.add(request.publicShowFollows()); }
        if (!fields.isEmpty()) {
            values.add(id);
            jdbc.update("UPDATE `user` SET " + String.join(",", fields)
                    + " WHERE id=? AND deleted=0 AND status=1 AND is_guest=0", values.toArray());
        }

        String changedNickname = (nickname != null && !Objects.equals(nickname, currentNickname)) ? nickname : null;
        String normalizedCurrentAvatar = currentAvatar == null ? "" : currentAvatar;
        String changedAvatar = (avatar != null && !Objects.equals(avatar, normalizedCurrentAvatar)) ? avatar : null;
        if (changedNickname != null || changedAvatar != null) {
            var reviewService = reviews.getIfAvailable();
            if (reviewService == null) {
                throw new BusinessException(503, "资料审核服务暂不可用");
            }
            reviewService.submit(id, currentNickname, currentAvatar, changedNickname, changedAvatar);
        }
    }

    private static boolean isSafeAvatarPath(String avatar) {
        if (avatar.isEmpty()) return true;
        if (!avatar.matches("/file/.{1,500}")) return false;
        String lower = avatar.toLowerCase(Locale.ROOT);
        return !lower.contains("..") && !lower.contains(".private")
                && !lower.contains("%2e") && !lower.contains("%2f") && !lower.contains("%5c")
                && !lower.contains("?") && !lower.contains("#") && !lower.contains(";")
                && avatar.chars().noneMatch(c -> c < 32 || c == 127);
    }
}
