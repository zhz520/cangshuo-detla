package com.delta.governance.service;

import com.delta.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

/** User-controlled visibility for the public display surfaces. */
@Service
@RequiredArgsConstructor
public class DisplayPrivacyService {
    // Existing TINYINT values 0/1 keep their old privacy meaning. Only 2 permits a public profile link.
    static final int HIDDEN = 0;
    static final int MASKED = 1;
    static final int PUBLIC_PROFILE = 2;
    private final JdbcTemplate jdbc;

    public Map<String, Object> current(Long userId) {
        var rows = jdbc.queryForList(
                "SELECT spend_rank_visible,purchase_feed_consent,updated_at FROM display_privacy WHERE user_id=?", userId);
        if (rows.isEmpty()) return Map.of("spendRankVisible", true, "spendRankPublicProfile", true,
                "purchaseFeedConsent", true);
        Map<String, Object> row = rows.get(0);
        int rankMode = number(row.get("spend_rank_visible"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("spendRankVisible", rankMode == MASKED || rankMode == PUBLIC_PROFILE);
        result.put("spendRankPublicProfile", rankMode == PUBLIC_PROFILE);
        result.put("purchaseFeedConsent", row.get("purchase_feed_consent") == null || number(row.get("purchase_feed_consent")) == 1);
        result.put("updatedAt", row.get("updated_at"));
        return result;
    }

    /** 排行与购买动态独立更新；并发首次保存撞到唯一键时，仅重试本次提交的字段。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> update(Long userId, Map<String, Object> body) {
        Boolean rankVisible = bool(body.get("spendRankVisible"), "消费排行展示设置无效");
        Boolean rankPublicProfile = bool(body.get("spendRankPublicProfile"), "消费排行主页展示设置无效");
        Boolean feedConsent = bool(body.get("purchaseFeedConsent"), "最近购买展示设置无效");
        if (rankVisible == null && rankPublicProfile == null && feedConsent == null)
            throw new BusinessException(400, "没有需要保存的展示设置");
        if (Boolean.FALSE.equals(rankVisible) && Boolean.TRUE.equals(rankPublicProfile))
            throw new BusinessException(400, "隐藏消费排行时不能公开主页");
        // A write to the unrelated feed setting cannot restore a concurrently revoked consent.
        Integer rankMode = null;
        if (Boolean.FALSE.equals(rankVisible)) rankMode = HIDDEN;
        else if (Boolean.TRUE.equals(rankPublicProfile)) rankMode = PUBLIC_PROFILE;
        else if (Boolean.TRUE.equals(rankVisible)) rankMode = MASKED; // old clients only see masked mode
        else if (Boolean.FALSE.equals(rankPublicProfile)) rankMode = -1; // downgrade without opting into ranking
        Integer feedMode = feedConsent == null ? null : feedConsent ? 1 : 0;
        int updated = updateExisting(userId, rankMode, feedMode);
        if (updated == 0) {
            try {
                jdbc.update("INSERT INTO display_privacy(user_id,spend_rank_visible,purchase_feed_consent) VALUES(?,?,?)",
                        userId, rankMode == null ? PUBLIC_PROFILE : (rankMode == -1 ? MASKED : rankMode), feedMode == null ? 1 : feedMode);
            } catch (DuplicateKeyException race) {
                updateExisting(userId, rankMode, feedMode);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>(current(userId));
        result.remove("updatedAt");
        return result;
    }

    private int updateExisting(Long userId, Integer rankMode, Integer feedMode) {
        return jdbc.update("""
                UPDATE display_privacy SET spend_rank_visible=
                    CASE WHEN ?=-1 THEN CASE WHEN spend_rank_visible=2 THEN 1 ELSE spend_rank_visible END
                         ELSE COALESCE(?,spend_rank_visible) END,
                    purchase_feed_consent=COALESCE(?,purchase_feed_consent)
                WHERE user_id=?
                """, rankMode, rankMode, feedMode, userId);
    }

    private static Boolean bool(Object value, String message) {
        if (value == null) return null;
        if (!(value instanceof Boolean)) throw new BusinessException(400, message);
        return (Boolean) value;
    }

    private static int number(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }
}
