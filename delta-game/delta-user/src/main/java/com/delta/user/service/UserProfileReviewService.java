package com.delta.user.service;

import com.delta.common.exception.BusinessException;
import com.delta.common.file.service.PublicImageEvents;
import com.delta.common.moderation.TextModerationService;
import com.delta.user.dto.UserProfileReviewVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 用户头像与昵称修改人工审核服务：提交后进入待审队列，客服或管理员通过后才生效。 */
@Service
@RequiredArgsConstructor
public class UserProfileReviewService {
    private static final Set<String> VALID_STATUSES = Set.of("PENDING", "APPROVED", "REJECTED", "CANCELLED");
    private static final String DEFAULT_REJECT_NOTE = "头像或昵称不符合规范，请修改后重新提交";

    @Autowired(required = false)
    private ApplicationEventPublisher mediaEvents;

    private final JdbcTemplate jdbc;
    private final ObjectProvider<TextModerationService> moderation;

    public UserProfileReviewVO latestForUser(long userId) {
        var pending = jdbc.query("""
                SELECT r.id,r.user_id,u.phone,r.current_nickname,r.current_avatar,
                       r.requested_nickname,r.requested_avatar,r.status,
                       r.reviewer_id,r.reviewer_role,NULL AS reviewer_name,
                       r.review_note,r.created_at,r.reviewed_at
                FROM user_profile_review r
                LEFT JOIN `user` u ON u.id=r.user_id
                WHERE r.user_id=? AND r.status='PENDING'
                ORDER BY r.id DESC LIMIT 1
                """, this::mapRow, userId);
        if (!pending.isEmpty()) return pending.get(0);
        var recent = jdbc.query("""
                SELECT r.id,r.user_id,u.phone,r.current_nickname,r.current_avatar,
                       r.requested_nickname,r.requested_avatar,r.status,
                       r.reviewer_id,r.reviewer_role,NULL AS reviewer_name,
                       r.review_note,r.created_at,r.reviewed_at
                FROM user_profile_review r
                LEFT JOIN `user` u ON u.id=r.user_id
                WHERE r.user_id=? AND r.status IN ('APPROVED','REJECTED')
                ORDER BY r.id DESC LIMIT 1
                """, this::mapRow, userId);
        if (!recent.isEmpty() && "REJECTED".equals(recent.get(0).getStatus())) {
            return recent.get(0);
        }
        return null;
    }

    @Transactional(rollbackFor = Exception.class)
    public void submit(long userId, String currentNickname, String currentAvatar,
                       String requestedNickname, String requestedAvatar) {
        if (requestedNickname == null && requestedAvatar == null) return;
        var existing = jdbc.query("""
                SELECT id,requested_nickname,requested_avatar
                FROM user_profile_review
                WHERE user_id=? AND status='PENDING'
                ORDER BY id DESC LIMIT 1 FOR UPDATE
                """, (rs, i) -> Map.of(
                "id", rs.getLong("id"),
                "nickname", rs.getString("requested_nickname") == null ? "" : rs.getString("requested_nickname"),
                "hasNickname", rs.getString("requested_nickname") != null,
                "avatar", rs.getString("requested_avatar") == null ? "" : rs.getString("requested_avatar"),
                "hasAvatar", rs.getString("requested_avatar") != null
        ), userId);

        if (!existing.isEmpty()) {
            var row = existing.get(0);
            long reviewId = (Long) row.get("id");
            String mergedNickname = requestedNickname != null
                    ? requestedNickname
                    : ((Boolean) row.get("hasNickname") ? (String) row.get("nickname") : null);
            String oldPendingAvatar = (Boolean) row.get("hasAvatar") ? (String) row.get("avatar") : null;
            String mergedAvatar = requestedAvatar != null ? requestedAvatar : oldPendingAvatar;

            // The staff decision names the exact proposal they saw, not a mutable slot.
            jdbc.update("UPDATE user_profile_review SET status='CANCELLED',reviewed_at=CURRENT_TIMESTAMP WHERE id=? AND status='PENDING'", reviewId);
            if (requestedAvatar != null && oldPendingAvatar != null
                    && !oldPendingAvatar.isBlank()
                    && !Objects.equals(oldPendingAvatar, requestedAvatar)
                    && !Objects.equals(oldPendingAvatar, currentAvatar)) {
                detachIfUnused(oldPendingAvatar, requestedAvatar);
            }
            requestedAvatar = mergedAvatar;
            requestedNickname = mergedNickname;
        }

        jdbc.update("""
                INSERT INTO user_profile_review(
                    user_id,current_nickname,current_avatar,requested_nickname,requested_avatar,status
                ) VALUES (?,?,?,?,?,'PENDING')
                """, userId, currentNickname, currentAvatar, requestedNickname, requestedAvatar);
    }

    @Transactional(rollbackFor = Exception.class)
    public void cancelPending(long userId) {
        jdbc.queryForList("SELECT id FROM `user` WHERE id=? FOR UPDATE", Long.class, userId);
        var rows = jdbc.query("""
                SELECT r.id,r.requested_avatar,u.avatar AS active_avatar
                FROM user_profile_review r
                LEFT JOIN `user` u ON u.id=r.user_id
                WHERE r.user_id=? AND r.status='PENDING'
                FOR UPDATE
                """, (rs, i) -> new String[]{
                String.valueOf(rs.getLong("id")),
                rs.getString("requested_avatar"),
                rs.getString("active_avatar")
        }, userId);
        if (rows.isEmpty()) return;
        jdbc.update("""
                UPDATE user_profile_review
                SET status='CANCELLED',updated_at=CURRENT_TIMESTAMP
                WHERE user_id=? AND status='PENDING'
                """, userId);
        for (String[] row : rows) {
            String pendingAvatar = row[1];
            String activeAvatar = row[2];
            if (pendingAvatar != null && !pendingAvatar.isBlank() && !Objects.equals(pendingAvatar, activeAvatar)) {
                detachIfUnused(pendingAvatar, activeAvatar);
            }
        }
    }

    public Map<String, Object> list(String rawStatus, String keyword, int pageNum, int pageSize) {
        int page = Math.max(1, pageNum);
        int size = Math.min(Math.max(1, pageSize), 100);
        String status = rawStatus == null ? "" : rawStatus.trim().toUpperCase(Locale.ROOT);
        if (!status.isEmpty() && !VALID_STATUSES.contains(status)) {
            throw new BusinessException(400, "审核状态无效");
        }
        String kw = keyword == null ? "" : keyword.trim();
        if (kw.length() > 64) throw new BusinessException(400, "搜索关键词过长");

        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (!status.isEmpty()) {
            where.append(" AND r.status=?");
            params.add(status);
        }
        if (!kw.isEmpty()) {
            String like = "%" + kw + "%";
            if (kw.matches("\\d{1,18}") || (kw.matches("\\d{19}") && kw.compareTo(Long.toString(Long.MAX_VALUE)) <= 0)) {
                where.append(" AND (r.user_id=? OR r.current_nickname LIKE ? OR r.requested_nickname LIKE ? OR u.phone LIKE ?)");
                params.add(Long.parseLong(kw));
                params.add(like);
                params.add(like);
                params.add(like);
            } else {
                where.append(" AND (r.current_nickname LIKE ? OR r.requested_nickname LIKE ? OR u.phone LIKE ?)");
                params.add(like);
                params.add(like);
                params.add(like);
            }
        }

        Long totalObj = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_profile_review r LEFT JOIN `user` u ON u.id=r.user_id" + where,
                Long.class, params.toArray());
        long total = totalObj == null ? 0L : totalObj;

        Long pendingObj = jdbc.queryForObject(
                "SELECT COUNT(*) FROM user_profile_review WHERE status='PENDING'", Long.class);
        long pendingCount = pendingObj == null ? 0L : pendingObj;

        List<Object> queryParams = new ArrayList<>(params);
        queryParams.add(size);
        queryParams.add((long) (page - 1) * size);
        var records = jdbc.query("""
                SELECT r.id,r.user_id,u.phone,r.current_nickname,r.current_avatar,
                       r.requested_nickname,r.requested_avatar,r.status,
                       r.reviewer_id,r.reviewer_role,COALESCE(a.nickname,a.username) AS reviewer_name,
                       r.review_note,r.created_at,r.reviewed_at
                FROM user_profile_review r
                LEFT JOIN `user` u ON u.id=r.user_id
                LEFT JOIN admin a ON a.id=r.reviewer_id
                """ + where + """
                 ORDER BY CASE WHEN r.status='PENDING' THEN 0 ELSE 1 END, r.id DESC
                LIMIT ? OFFSET ?
                """, this::mapRow, queryParams.toArray());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("records", records);
        result.put("total", total);
        result.put("pendingCount", pendingCount);
        result.put("pageNum", page);
        result.put("pageSize", size);
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public void review(long reviewId, boolean approved, String rawNote, long reviewerId, String reviewerRole) {
        String note = rawNote == null ? "" : rawNote.trim();
        if (note.length() > 255) throw new BusinessException(400, "审核备注不能超过255字");
        if (!approved && note.isEmpty()) note = DEFAULT_REJECT_NOTE;

        var owners = jdbc.queryForList("SELECT user_id FROM user_profile_review WHERE id=?", Long.class, reviewId);
        if (owners.isEmpty()) throw new BusinessException(404, "资料审核记录不存在");
        jdbc.queryForList("SELECT id FROM `user` WHERE id=? FOR UPDATE", Long.class, owners.get(0));
        var rows = jdbc.query("""
                SELECT id,user_id,requested_nickname,requested_avatar,status
                FROM user_profile_review WHERE id=? FOR UPDATE
                """, (rs, i) -> {
            var vo = new UserProfileReviewVO();
            vo.setId(rs.getLong("id"));
            vo.setUserId(rs.getLong("user_id"));
            vo.setRequestedNickname(rs.getString("requested_nickname"));
            vo.setRequestedAvatar(rs.getString("requested_avatar"));
            vo.setStatus(rs.getString("status"));
            return vo;
        }, reviewId);
        if (rows.isEmpty()) throw new BusinessException(404, "资料审核记录不存在");
        var record = rows.get(0);
        if (!"PENDING".equals(record.getStatus())) {
            throw new BusinessException(409, "该资料修改申请已处理，无需重复审核");
        }

        if (approved) {
            var users = jdbc.query("""
                    SELECT nickname,avatar FROM `user`
                    WHERE id=? AND deleted=0 AND status=1 AND is_guest=0 FOR UPDATE
                    """, (rs, i) -> new String[]{rs.getString("nickname"), rs.getString("avatar")}, record.getUserId());
            if (users.isEmpty()) {
                throw new BusinessException(409, "用户账号不可用，无法通过资料修改");
            }
            String activeAvatar = users.get(0)[1];
            String nextNickname = record.getRequestedNickname();
            String nextAvatar = record.getRequestedAvatar();
            if (nextAvatar != null && !nextAvatar.isEmpty() && !com.delta.common.file.OwnedImagePath.valid(nextAvatar))
                throw new BusinessException(400, "待审头像不属于当前站点");
            var filter = moderation.getIfAvailable();
            if (filter != null && nextNickname != null && filter.containsSensitiveWord(nextNickname)) {
                throw new BusinessException(400, "申请昵称命中敏感词，请驳回该申请");
            }

            List<String> fields = new ArrayList<>();
            List<Object> values = new ArrayList<>();
            if (nextNickname != null) { fields.add("nickname=?"); values.add(nextNickname); }
            if (nextAvatar != null) { fields.add("avatar=?"); values.add(nextAvatar); }
            if (!fields.isEmpty()) {
                values.add(record.getUserId());
                jdbc.update("UPDATE `user` SET " + String.join(",", fields)
                        + " WHERE id=? AND deleted=0 AND status=1 AND is_guest=0", values.toArray());
            }

            jdbc.update("""
                    UPDATE user_profile_review
                    SET status='APPROVED',reviewer_id=?,reviewer_role=?,review_note=?,
                        reviewed_at=CURRENT_TIMESTAMP,updated_at=CURRENT_TIMESTAMP
                    WHERE id=? AND status='PENDING'
                    """, reviewerId, reviewerRole, note.isEmpty() ? null : note, reviewId);

            if (nextAvatar != null && activeAvatar != null && !activeAvatar.isBlank()
                    && !Objects.equals(activeAvatar, nextAvatar)) {
                detachIfUnused(activeAvatar, nextAvatar);
            }
            return;
        }

        String activeAvatar = jdbc.query("SELECT COALESCE(avatar, '') AS avatar FROM `user` WHERE id=?",
                (rs, i) -> rs.getString("avatar"), record.getUserId()).stream().findFirst().orElse(null);
        jdbc.update("""
                UPDATE user_profile_review
                SET status='REJECTED',reviewer_id=?,reviewer_role=?,review_note=?,
                    reviewed_at=CURRENT_TIMESTAMP,updated_at=CURRENT_TIMESTAMP
                WHERE id=? AND status='PENDING'
                """, reviewerId, reviewerRole, note, reviewId);

        String rejectedAvatar = record.getRequestedAvatar();
        if (rejectedAvatar != null && !rejectedAvatar.isBlank() && !Objects.equals(rejectedAvatar, activeAvatar)) {
            detachIfUnused(rejectedAvatar, activeAvatar);
        }
    }

    private void detachIfUnused(String oldUrl, String keptUrl) {
        if (mediaEvents != null) {
            PublicImageEvents.detached(mediaEvents, PublicImageEvents.fields(oldUrl), PublicImageEvents.fields(keptUrl));
        }
    }

    private UserProfileReviewVO mapRow(ResultSet rs, int rowNum) throws SQLException {
        var vo = new UserProfileReviewVO();
        vo.setId(rs.getLong("id"));
        vo.setUserId(rs.getLong("user_id"));
        vo.setPhone(maskPhone(rs.getString("phone")));
        vo.setCurrentNickname(rs.getString("current_nickname"));
        vo.setCurrentAvatar(rs.getString("current_avatar"));
        vo.setRequestedNickname(rs.getString("requested_nickname"));
        vo.setRequestedAvatar(rs.getString("requested_avatar"));
        vo.setStatus(rs.getString("status"));
        long reviewerId = rs.getLong("reviewer_id");
        vo.setReviewerId(rs.wasNull() ? null : reviewerId);
        vo.setReviewerRole(rs.getString("reviewer_role"));
        vo.setReviewerName(rs.getString("reviewer_name"));
        vo.setReviewNote(rs.getString("review_note"));
        Timestamp created = rs.getTimestamp("created_at");
        vo.setCreatedAt(created == null ? null : created.toLocalDateTime());
        Timestamp reviewed = rs.getTimestamp("reviewed_at");
        vo.setReviewedAt(reviewed == null ? null : reviewed.toLocalDateTime());
        return vo;
    }

    private static String maskPhone(String phone) {
        if (phone == null || phone.isBlank()) return null;
        String clean = phone.trim();
        return clean.matches("1\\d{10}") ? clean.substring(0, 3) + "****" + clean.substring(7) : clean;
    }
}
