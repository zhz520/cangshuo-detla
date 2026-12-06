package com.delta.player.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.delta.common.redis.service.RedisService;
import com.delta.player.entity.PlayerLevel;
import com.delta.player.mapper.PlayerLevelMapper;
import com.delta.system.service.ContentConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.Map;

@Service
public class PlayerLevelService extends ServiceImpl<PlayerLevelMapper, PlayerLevel> {
    @Autowired(required = false)
    private ContentConfigService contentConfigs;
    @Autowired(required = false)
    private RedisService redis;

    public List<PlayerLevel> ordered(boolean enabledOnly) {
        List<PlayerLevel> rows = list(new LambdaQueryWrapper<PlayerLevel>().eq(enabledOnly, PlayerLevel::getStatus, 1)
                .orderByAsc(PlayerLevel::getSortOrder).orderByAsc(PlayerLevel::getId));
        Map<Integer, PlayerLevelIconCodec.IconMeta> icons = iconsById();
        for (PlayerLevel row : rows) {
            applyIcon(row, icons.get(row.getId()));
        }
        return rows;
    }

    public Map<Integer, PlayerLevelIconCodec.IconMeta> iconsById() {
        return PlayerLevelIconCodec.loadMap(contentConfigs, redis);
    }

    public PlayerLevelIconCodec.IconMeta iconOf(Integer id) {
        return id == null ? null : iconsById().get(id);
    }

    public void saveIcon(Integer id, String iconPreset, String iconUrl) {
        PlayerLevelIconCodec.IconMeta meta = PlayerLevelIconCodec.normalize(iconPreset, iconUrl);
        PlayerLevelIconCodec.saveEntry(contentConfigs, redis, id, meta);
    }

    public void removeIcon(Integer id) {
        PlayerLevelIconCodec.removeEntry(contentConfigs, redis, id);
    }

    private static void applyIcon(PlayerLevel row, PlayerLevelIconCodec.IconMeta meta) {
        row.setIconPreset(meta == null ? "" : meta.iconPreset());
        row.setIconUrl(meta == null ? "" : meta.iconUrl());
    }

    public String name(Integer id) {
        PlayerLevel level = id == null ? null : getById(id);
        return level == null ? "Lv." + (id == null ? 1 : id) : level.getName();
    }
}
