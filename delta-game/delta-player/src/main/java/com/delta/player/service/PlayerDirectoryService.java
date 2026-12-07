package com.delta.player.service;

import com.delta.common.domain.OrderCapacity;
import com.delta.common.domain.PageQuery;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.exception.BusinessException;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.order.service.OrderAssignmentRules;
import com.delta.player.dto.PublicPlayerVO;
import com.delta.player.entity.Player;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class PlayerDirectoryService {
    private final PlayerService players;
    private final PlayerLevelService levels;
    private final com.delta.common.mapper.OrderCapacityMapper capacityMapper;
    private final JdbcTemplate jdbc;
    private final SysConfigService configs;
    private final CrossModuleMapper statistics;

    public void requireEnabled() {
        if ("false".equalsIgnoreCase(configs.getConfigValue("player.directory.enabled", "true"))) {
            throw new BusinessException(403, "打手目录暂未开放");
        }
    }

    public LambdaQueryWrapper<Player> visibleQuery() {
        return new LambdaQueryWrapper<Player>().eq(Player::getStatus,"ACTIVE")
                .inSql(Player::getLevel,"SELECT id FROM player_level WHERE status=1 AND deleted=0");
    }

    /** Checkout receives only public candidate fields, never the underlying player entity. */
    public Map<String, Object> checkoutCandidates(PageQuery query, String keyword) {
        if (keyword != null && keyword.length() > 50) throw new BusinessException(400, "搜索内容过长");
        var filter = visibleQuery().like(keyword != null && !keyword.isBlank(), Player::getNickname, keyword)
                .orderByDesc(Player::getIsOnline).orderByDesc(Player::getAvgRating);
        var page = players.page(new Page<>(query.getPageNum(), query.getPageSize()), filter);
        var safe = new Page<Map<String, Object>>(page.getCurrent(), page.getSize(), page.getTotal());
        safe.setRecords(page.getRecords().stream().map(this::checkoutRow).toList());
        return Map.of("players", safe, "maxConcurrent", OrderAssignmentRules.maxConcurrent(configs));
    }

    private Map<String, Object> checkoutRow(Player player) {
        var view = view(player);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", player.getId()); row.put("nickname", player.getNickname()); row.put("avatar", player.getAvatar());
        row.put("levelName", view.getLevelName()); row.put("priceIncreaseRate", view.getPriceIncreaseRate());
        row.put("isOnline", player.getIsOnline()); row.put("avgRating", player.getAvgRating());
        row.put("completedOrders", statistics.selectPlayerCompletedOrders(player.getId()));
        row.put("activeOrders", OrderAssignmentRules.activeOrders(statistics, player.getId()));
        return row;
    }
    public Player requireVisible(Long id) {
        requireEnabled();
        Player player=players.getOne(new LambdaQueryWrapper<Player>().eq(Player::getStatus,"ACTIVE").inSql(Player::getLevel,"SELECT id FROM player_level WHERE status=1 AND deleted=0").eq(Player::getId,id));
        if(player==null) throw new BusinessException(404,"打手不存在或暂未开放展示");
        return player;
    }
    public PublicPlayerVO view(Player player) {
        PublicPlayerVO vo=PublicPlayerVO.from(player);
        vo.setLevelName(levels.name(player.getLevel()));
        var icon = levels.iconOf(player.getLevel());
        vo.setLevelIconPreset(icon == null ? "" : icon.iconPreset());
        vo.setLevelIconUrl(icon == null ? "" : icon.iconUrl());
        var level=levels.getById(player.getLevel());
        java.math.BigDecimal rate=player.getPriceIncreaseRate();
        vo.setPriceIncreaseRate(rate!=null&&rate.signum()>=0?rate:
                level!=null&&level.getPriceIncreaseRate()!=null?level.getPriceIncreaseRate():java.math.BigDecimal.ZERO);
        return vo;
    }
    /** Resolve capacity once for the visible online players; listing never reserves capacity. */
    public List<PublicPlayerVO> visiblePage(List<Player> page) {
        var ids=page.stream().filter(p->Integer.valueOf(1).equals(p.getIsOnline())).map(Player::getId).toList();
        Set<Long> full=Set.of();
        if(!ids.isEmpty()) {
            int capacity=OrderCapacity.limit(configs.getConfigValue(OrderCapacity.KEY, OrderCapacity.DEFAULT));
            full=new HashSet<>(capacityMapper.full(ids,capacity));
        }
        var busy=full;
        return page.stream().map(player->{
            PublicPlayerVO vo=view(player);
            boolean online=Integer.valueOf(1).equals(player.getIsOnline());
            boolean available=online&&!busy.contains(player.getId());
            vo.setCanOrder(available);
            vo.setOrderUnavailableReason(!online?"打手暂未上线接单":available?"":"打手当前订单已满，请稍后再来");
            return vo;
        }).toList();
    }
    public PublicPlayerVO detail(Long id) {
        PublicPlayerVO vo=visiblePage(List.of(requireVisible(id))).get(0);
        long followers=0;boolean following=false;
        try {
            Long count=jdbc.queryForObject("SELECT COUNT(*) FROM player_follow WHERE player_id=?",Long.class,id);
            followers=count==null?0:count;
            try {
                Long userId=com.delta.common.security.utils.SecurityUtils.getUserId();
                Long mine=jdbc.queryForObject("SELECT COUNT(*) FROM player_follow WHERE user_id=? AND player_id=?",Long.class,userId,id);
                following=mine!=null&&mine>0;
            } catch (Exception ignored) {}
        } catch (Exception ignored) {
            // Older instances are made compatible by DatabaseCompatibility before traffic is served.
        }
        vo.setFollowerCount(followers);
        vo.setFollowing(following);
        return vo;
    }
}
