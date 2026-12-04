package com.delta.user.service;

import com.delta.common.customer.BuyerPrivacy;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.PageResult;
import com.delta.common.membership.CustomerMembershipQuery;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantRegistry;
import com.delta.common.utils.ImageListUtils;
import com.delta.user.dto.PublicPlayerCard;
import com.delta.user.dto.PublicUserHome;
import com.delta.user.dto.PublicUserReview;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** 只返回可公开用户的主页和子列表；评价与关注各自检查该主页的展示开关。 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class PublicUserHomeService {
    private final JdbcTemplate jdbc;
    private final CustomerMembershipQuery memberships;
    private final TenantRegistry tenants;

    private static final String PUBLIC_USER = " FROM `user` u WHERE u.id=? AND u.status=1 AND u.deleted=0 AND u.is_guest=0";
    private static final String VISIBLE_PLAYERS = """
            (SELECT p.id,p.openid,p.nickname,p.avatar,p.is_online,pl.name AS level_name,p.avg_rating
             FROM player p JOIN player_level pl ON pl.id=p.level AND pl.status=1 AND pl.deleted=0
             WHERE p.status='ACTIVE' AND p.deleted=0 AND NOT EXISTS
                (SELECT 1 FROM sys_config WHERE config_key='player.directory.enabled' AND LOWER(config_value)='false')) vp
            """;
    private static final String CARD_FIELDS = "vp.id,vp.nickname,vp.avatar,vp.is_online,vp.level_name,vp.avg_rating";
    private static final String REVIEWS = " WHERE r.user_id=? AND r.deleted=0 AND r.anonymous=0";
    private static final String FOLLOWS = " FROM player_follow f JOIN " + VISIBLE_PLAYERS + " ON vp.id=f.player_id WHERE f.user_id=?";
    private static final String REVIEW_COUNT = "SELECT COUNT(*) FROM review r" + REVIEWS;
    private static final String FOLLOW_COUNT = "SELECT COUNT(*)" + FOLLOWS;

    /** 先要求解析到租户，仅按公开投影读取主页，并对昵称和头像做公开展示处理。 */
    public Optional<PublicUserHome> find(long id) {
        requireTenant();
        var rows = jdbc.query("SELECT u.nickname,u.avatar,u.bio,u.public_show_reviews,u.public_show_follows,"
                + "CAST(u.created_at AS DATE) AS joined_at,CURRENT_DATE AS today" + PUBLIC_USER, (rs, i) -> new Summary(
                BuyerPrivacy.maskPhone(rs.getString("nickname")), BuyerPrivacy.publicAvatar(rs.getString("avatar")),
                BuyerPrivacy.maskPhone(rs.getString("bio")), rs.getInt("public_show_reviews") == 1,
                rs.getInt("public_show_follows") == 1, rs.getObject("joined_at", LocalDate.class),
                rs.getObject("today", LocalDate.class)), id);
        if (rows.isEmpty()) return Optional.empty();
        var u = rows.get(0);
        var tier = memberships.find(List.of(id)).get(id);
        var cards = jdbc.query("SELECT " + CARD_FIELDS + " FROM " + VISIBLE_PLAYERS
                + " JOIN `user` u ON u.openid=vp.openid WHERE u.id=? AND u.openid<>'' ORDER BY vp.id LIMIT 1",
                PublicUserHomeService::card, id);
        var card = cards.isEmpty() ? null : cards.get(0);
        long days = u.joined() == null ? 1 : Math.max(1, ChronoUnit.DAYS.between(u.joined(), u.today()) + 1);
        return Optional.of(new PublicUserHome(Long.toString(id), u.nickname(), u.avatar(),
                tier == null ? null : tier.forPublic(), card == null ? null : card.playerId(), card != null,
                u.reviews() ? count(REVIEW_COUNT, id) : 0, u.joined() == null ? null : u.joined().toString(),
                u.bio(), days, u.follows() ? count(FOLLOW_COUNT, id) : 0, u.reviews(), u.follows(), card));
    }

    /** 先检查该主页及评价可见性，只返回允许公开的评价投影。 */
    public Optional<PageResult<PublicUserReview>> reviews(long id, PageQuery query) {
        return page(id, query, "public_show_reviews", REVIEW_COUNT, """
                SELECT r.id,r.rating,r.content,r.images,CAST(r.created_at AS DATE) AS created_at,
                       prod.id AS product_id,prod.name AS product_name,vp.id AS player_id,vp.nickname AS player_nickname
                FROM review r LEFT JOIN product prod ON prod.id=r.product_id AND prod.deleted=0 AND prod.status=1
                """ + "LEFT JOIN " + VISIBLE_PLAYERS + " ON vp.id=r.player_id" + REVIEWS
                + " ORDER BY r.created_at DESC,r.id DESC LIMIT ? OFFSET ?", (rs, i) -> new PublicUserReview(
                rs.getString("id"), rs.getInt("rating"), BuyerPrivacy.maskPhone(rs.getString("content")),
                images(rs.getString("images")), rs.getString("created_at"), rs.getString("product_id"),
                BuyerPrivacy.maskPhone(rs.getString("product_name")), rs.getString("player_id"),
                BuyerPrivacy.maskPhone(rs.getString("player_nickname"))));
    }

    /** 按主页的关注公开设置分页；不将用户私下关注当作公共数据。 */
    public Optional<PageResult<PublicPlayerCard>> follows(long id, PageQuery query) {
        return page(id, query, "public_show_follows", FOLLOW_COUNT, "SELECT " + CARD_FIELDS + FOLLOWS
                + " ORDER BY f.created_at DESC,f.player_id DESC LIMIT ? OFFSET ?", PublicUserHomeService::card);
    }

    // Visibility, count and rows are from the same tenant and database snapshot.
    private <T> Optional<PageResult<T>> page(long id, PageQuery query, String visibilityColumn,
                                              String countSql, String pageSql, RowMapper<T> mapper) {
        requireTenant();
        var visibility = jdbc.query("SELECT u." + visibilityColumn + PUBLIC_USER, (rs, i) -> rs.getInt(1) == 1, id);
        if (visibility.isEmpty()) return Optional.empty();
        long total = visibility.get(0) ? count(countSql, id) : 0;
        int size = query.getPageSize();
        long offset = (query.getPageNum() - 1L) * size;
        List<T> rows = offset >= total ? List.of() : jdbc.query(pageSql, mapper, id, size, offset);
        return Optional.of(PageResult.of(total, rows));
    }

    private long count(String sql, long id) {
        return jdbc.queryForObject(sql, Long.class, id);
    }

    private void requireTenant() {
        if (tenants.isSharedEnabled()) TenantContext.requireId();
    }

    private static PublicPlayerCard card(ResultSet rs, int index) throws SQLException {
        return new PublicPlayerCard(rs.getString("id"), BuyerPrivacy.maskPhone(rs.getString("nickname")),
                BuyerPrivacy.publicAvatar(rs.getString("avatar")), rs.getInt("is_online") == 1,
                BuyerPrivacy.maskPhone(rs.getString("level_name")), rs.getBigDecimal("avg_rating"));
    }

    private static List<String> images(String raw) {
        String normalized = ImageListUtils.normalize(raw);
        return normalized == null ? List.of() : Arrays.stream(normalized.split(",")).map(BuyerPrivacy::publicAvatar)
                .filter(Objects::nonNull).limit(9).toList();
    }

    private record Summary(String nickname, String avatar, String bio, boolean reviews, boolean follows,
                           LocalDate joined, LocalDate today) {}
}
