package com.delta.user.service;

import com.delta.common.file.service.PublicImageEvents;
import com.delta.common.exception.BusinessException;
import com.delta.common.moderation.TextModerationService;
import com.delta.user.dto.UserProfileUpdateRequest;
import com.delta.user.dto.UserProfileVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class UserProfileService {
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.context.ApplicationEventPublisher mediaEvents;

    private final JdbcTemplate jdbc;
    private final WalletService wallets;
    private final ObjectProvider<TextModerationService> moderation;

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
        return profile;
    }

    @org.springframework.transaction.annotation.Transactional
    public void update(long id, UserProfileUpdateRequest request) {
        String nickname = request.nickname(), avatar = request.avatar();
        String bio = request.bio() == null ? null : request.bio().replaceAll("(?U)\\s+", " ").strip();
        if (nickname != null && (nickname.isBlank() || nickname.length() > 64))
            throw new BusinessException(400, "昵称长度不符合要求");
        if (bio != null && bio.codePointCount(0, bio.length()) > 160)
            throw new BusinessException(400, "个性签名不能超过160字");
        var filter = moderation.getIfAvailable();
        if (filter != null && ((nickname != null && filter.containsSensitiveWord(nickname))
                || (bio != null && !bio.isEmpty() && filter.containsSensitiveWord(bio))))
            throw new BusinessException(400, "昵称或签名包含违规内容，请修改后重试");
        if (avatar != null && !(avatar.isEmpty() || avatar.matches("/file/.{1,500}")))
            throw new BusinessException(400, "头像地址无效");

        // Update only submitted fields, never unhide the other tab on partial/concurrent edits.
        List<String> fields = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        if (nickname != null) { fields.add("nickname=?"); values.add(nickname); }
        if (avatar != null) { fields.add("avatar=?"); values.add(avatar); }
        if (bio != null) { fields.add("bio=?"); values.add(bio.isEmpty() ? null : bio); }
        if (request.publicShowReviews() != null) { fields.add("public_show_reviews=?"); values.add(request.publicShowReviews()); }
        if (request.publicShowFollows() != null) { fields.add("public_show_follows=?"); values.add(request.publicShowFollows()); }
        if (fields.isEmpty()) return;
        values.add(id);
        var oldAvatar = avatar == null ? List.<String>of() : jdbc.query(
                "SELECT avatar FROM `user` WHERE id=? AND deleted=0 AND status=1 AND is_guest=0 FOR UPDATE",
                (row, index) -> row.getString(1), id);
        int updated = jdbc.update("UPDATE `user` SET " + String.join(",", fields)
                + " WHERE id=? AND deleted=0 AND status=1 AND is_guest=0", values.toArray());
        if (updated == 1 && !oldAvatar.isEmpty())
            PublicImageEvents.detached(mediaEvents, PublicImageEvents.fields(oldAvatar.get(0)), PublicImageEvents.fields(avatar));
    }
}
