package com.delta.user.service;

import com.delta.common.customer.BuyerPrivacy;
import com.delta.common.membership.CustomerMembershipQuery;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantRegistry;
import com.delta.order.service.ReviewAuthorConsent;
import com.delta.user.dto.PublicUserHome;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class PublicUserHomeService {
    private final JdbcTemplate jdbc;
    private final CustomerMembershipQuery memberships;
    private final TenantRegistry tenants;

    @Transactional(readOnly = true)
    public Optional<PublicUserHome> find(long id) {
        if (tenants.isSharedEnabled()) TenantContext.requireId();
        var users = jdbc.query("""
                SELECT u.nickname, u.avatar, CAST(u.created_at AS DATE) AS joined_at,
                       (SELECT MIN(p.id) FROM player p JOIN player_level pl ON pl.id=p.level
                        WHERE p.openid=u.openid AND u.openid<>'' AND p.status='ACTIVE' AND p.deleted=0
                        AND pl.status=1 AND pl.deleted=0
                        AND NOT EXISTS (SELECT 1 FROM sys_config c WHERE c.config_key='player.directory.enabled'
                                        AND LOWER(c.config_value)='false')) AS player_id,
                       (SELECT COUNT(*) FROM review r WHERE r.user_id=u.id AND r.deleted=0 AND
                """ + ReviewAuthorConsent.MATCH + """
                       ) AS review_count
                FROM `user` u WHERE u.id=? AND u.status=1 AND u.deleted=0 AND COALESCE(u.is_guest,0)=0
                """, (rs, rowNum) -> new Summary(
                BuyerPrivacy.maskPhone(rs.getString("nickname")), BuyerPrivacy.publicAvatar(rs.getString("avatar")),
                rs.getString("player_id"), rs.getLong("review_count"), rs.getObject("joined_at", LocalDate.class)), id);
        if (users.isEmpty()) return Optional.empty();
        var user = users.get(0);
        var tier = memberships.find(List.of(id)).get(id);
        return Optional.of(new PublicUserHome(Long.toString(id), user.nickname(), user.avatar(),
                tier == null ? null : tier.forPublic(), user.playerId(), user.playerId() != null,
                user.reviewCount(), user.joinedAt() == null ? null : user.joinedAt().toString()));
    }

    private record Summary(String nickname, String avatar, String playerId, long reviewCount, LocalDate joinedAt) {}
}
