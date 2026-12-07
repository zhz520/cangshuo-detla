package com.delta.player.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.TypeReference;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.exception.BusinessException;
import com.delta.common.redis.service.RedisService;
import com.delta.system.entity.ContentConfig;
import com.delta.system.service.ContentConfigService;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** 打手等级分类图标（28 种内置动效图标 + 自定义图片地址），存储在 content_config 内部键中（零数据库迁移）。 */
public final class PlayerLevelIconCodec {
    public static final String ICONS_CONTENT_KEY = "player_level_icons";
    private static final String CACHE_KEY = "player:level:icons:v1";

    public static final List<String> BUILTIN_PRESETS = List.of(
            "crest_shield", "crest_medal", "crest_star", "crest_diamond",
            "crest_trophy", "crest_laurel", "crest_crown", "crest_prism",
            "crown", "eclipse_crown", "immortal_halo", "celestial_orb",
            "jade_totem", "diamond", "shield", "sword",
            "flame", "lightning", "star", "wings",
            "lotus", "dragon", "phoenix", "trident",
            "gem", "medal", "trophy", "spark"
    );
    private static final Set<String> ALLOWED_PRESETS = Set.of(
            "crest_shield", "crest_medal", "crest_star", "crest_diamond",
            "crest_trophy", "crest_laurel", "crest_crown", "crest_prism",
            "crown", "eclipse_crown", "immortal_halo", "celestial_orb",
            "jade_totem", "diamond", "shield", "sword",
            "flame", "lightning", "star", "wings",
            "lotus", "dragon", "phoenix", "trident",
            "gem", "medal", "trophy", "spark",
            "custom"
    );

    public record IconMeta(String iconPreset, String iconUrl) {}

    private PlayerLevelIconCodec() {}

    public static String normalizePreset(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String key = raw.trim().toLowerCase(Locale.ROOT);
        if (!ALLOWED_PRESETS.contains(key)) {
            throw new BusinessException(400, "打手等级图标类型无效");
        }
        return key;
    }

    public static String normalizeUrl(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String url = raw.trim();
        if (url.length() > 512) throw new BusinessException(400, "自定义图标地址过长");
        if (url.contains("<") || url.contains(">") || url.contains("\"") || url.contains("'")
                || url.chars().anyMatch(c -> c < 32 || c == 127)) {
            throw new BusinessException(400, "自定义图标地址包含非法字符");
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException(400, "自定义图标地址格式无效");
        }
        boolean local = url.startsWith("/file/") && uri.getRawQuery() == null && uri.getRawFragment() == null;
        boolean external = "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null;
        if (local && !com.delta.common.file.OwnedImagePath.valid(url)
                && !(com.delta.common.tenant.TenantContext.currentIdOrNull() == null
                && url.matches("/file/[A-Za-z0-9_-]{1,96}\\.(?i:png|jpe?g|gif|webp)")))
            throw new BusinessException(400, "自定义图标须属于当前站点");
        if (external && uri.getPath().startsWith("/file/"))
            throw new BusinessException(400, "站点上传图片必须使用本站相对地址");
        if (!local && !external) throw new BusinessException(400, "自定义图标地址必须是公开文件或 HTTPS 图片");
        String rawPath = uri.getRawPath().toLowerCase(Locale.ROOT);
        String path = uri.getPath().toLowerCase(Locale.ROOT);
        if (rawPath.contains("%2f") || rawPath.contains("%5c") || path.contains("%") || path.contains(";")
                || path.chars().anyMatch(c -> c < 32 || c == 127)
                || java.util.Arrays.stream(path.split("/")).anyMatch(Set.of(".", "..", ".private")::contains)) {
            throw new BusinessException(400, "自定义图标地址不允许引用私有或相对路径");
        }
        return url;
    }

    public static IconMeta normalize(String rawPreset, String rawUrl) {
        String preset = normalizePreset(rawPreset);
        String url = normalizeUrl(rawUrl);
        if ("custom".equals(preset)) {
            if (url.isEmpty()) throw new BusinessException(400, "选择自定义图标时请先上传或填写图片地址");
            return new IconMeta("custom", url);
        }
        if (preset.isEmpty() && !url.isEmpty()) {
            return new IconMeta("custom", url);
        }
        return new IconMeta(preset, "");
    }

    public static Map<Integer, IconMeta> loadMap(ContentConfigService contents, RedisService redis) {
        if (contents == null) return Map.of();
        if (redis != null) {
            try {
                Object cached = redis.get(CACHE_KEY);
                if (cached instanceof String json && !json.isBlank()) {
                    return parseMap(json);
                }
            } catch (Exception ignored) {}
        }
        try {
            ContentConfig row = contents.getOne(
                    new LambdaQueryWrapper<ContentConfig>().eq(ContentConfig::getConfigKey, ICONS_CONTENT_KEY));
            String json = row == null || row.getConfigValue() == null ? "{}" : row.getConfigValue();
            if (redis != null) {
                try { redis.set(CACHE_KEY, json, 10, TimeUnit.MINUTES); } catch (Exception ignored) {}
            }
            return parseMap(json);
        } catch (Exception ignored) {
            return Map.of();
        }
    }

    public static void saveEntry(ContentConfigService contents, RedisService redis, Integer levelId, IconMeta meta) {
        if (contents == null || levelId == null) return;
        Map<String, IconMeta> map = new LinkedHashMap<>();
        loadMap(contents, null).forEach((k, v) -> map.put(String.valueOf(k), v));
        if (meta == null || (meta.iconPreset().isEmpty() && meta.iconUrl().isEmpty())) {
            map.remove(String.valueOf(levelId));
        } else {
            map.put(String.valueOf(levelId), meta);
        }
        persistMap(contents, redis, map);
    }

    public static void removeEntry(ContentConfigService contents, RedisService redis, Integer levelId) {
        saveEntry(contents, redis, levelId, null);
    }

    private static void persistMap(ContentConfigService contents, RedisService redis, Map<String, IconMeta> map) {
        String json = JSON.toJSONString(map);
        ContentConfig existing = contents.getOne(
                new LambdaQueryWrapper<ContentConfig>().eq(ContentConfig::getConfigKey, ICONS_CONTENT_KEY));
        if (existing == null) {
            ContentConfig created = new ContentConfig();
            created.setConfigKey(ICONS_CONTENT_KEY);
            created.setRemark("打手等级图标配置（内部）");
            created.setConfigValue(json);
            contents.save(created);
        } else {
            existing.setConfigValue(json);
            contents.updateById(existing);
        }
        if (redis != null) {
            try { redis.delete(CACHE_KEY); } catch (Exception ignored) {}
        }
    }

    private static Map<Integer, IconMeta> parseMap(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            Map<String, IconMeta> raw = JSON.parseObject(json, new TypeReference<>() {});
            if (raw == null || raw.isEmpty()) return Map.of();
            Map<Integer, IconMeta> out = new LinkedHashMap<>();
            raw.forEach((k, v) -> {
                if (v == null) return;
                try {
                    int id = Integer.parseInt(k);
                    IconMeta icon = normalize(v.iconPreset(), v.iconUrl());
                    if (!icon.iconPreset().isEmpty()) out.put(id, icon);
                } catch (NumberFormatException | BusinessException ignored) {}
            });
            return out;
        } catch (Exception ignored) {
            return Map.of();
        }
    }
}
