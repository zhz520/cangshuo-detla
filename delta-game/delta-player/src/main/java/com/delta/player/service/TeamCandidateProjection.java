package com.delta.player.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.player.entity.Player;

import java.util.Map;

/** Role-aware projection: level metadata is not loaded or exposed to player callers. */
final class TeamCandidateProjection {
    private TeamCandidateProjection() {}

    static Page<OrderTeamService.Candidate> page(Page<Player> result, boolean staff,
                                                  PlayerLevelService levels, CrossModuleMapper identities) {
        var names = staff ? OrderCandidateLevelNames.load(levels, result.getRecords()) : Map.<Integer, String>of();
        var out = new Page<OrderTeamService.Candidate>(result.getCurrent(), result.getSize(), result.getTotal());
        out.setRecords(result.getRecords().stream().map(player -> new OrderTeamService.Candidate(player.getId(), player.getNickname(), player.getAvatar(),
                player.getAvgRating(), identities.selectPlayerCompletedOrders(player.getId()), identities.countActivePlayerOrders(player.getId()),
                staff ? player.getLevel() : null, player.getLevel() == null ? null : names.get(player.getLevel()))).toList());
        return out;
    }
}
