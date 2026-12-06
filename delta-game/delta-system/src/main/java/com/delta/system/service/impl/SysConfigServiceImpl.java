package com.delta.system.service.impl;

import com.delta.common.file.service.PublicImageEvents;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.delta.common.redis.service.RedisService;
import com.delta.system.dto.RechargePackage;
import com.delta.system.entity.ContentConfig;
import com.delta.system.entity.SysConfig;
import com.delta.system.mapper.SysConfigMapper;
import com.delta.system.service.ContentConfigService;
import com.delta.system.service.SysConfigService;
import com.delta.system.service.config.AdminConfigProjection;
import com.delta.system.service.config.ConfigEdits;
import com.delta.system.service.config.InstanceWebUrls;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** 统一系统配置的读缓存与写入失效逻辑；后台编辑视图与业务读取使用不同入口。 */
@Service
@RequiredArgsConstructor
public class SysConfigServiceImpl extends ServiceImpl<SysConfigMapper, SysConfig> implements SysConfigService {
    private static final String CACHE_PREFIX = "sys_config:";
    private static final String EFFECTS_CACHE_KEY = CACHE_PREFIX + RechargePackageEffectCodec.EFFECTS_CONTENT_KEY;
    private static final List<RechargePackage> DEFAULT_RECHARGE_PACKAGES = List.of(
            packageOf("100", "基础套餐", "100", "10", 1),
            packageOf("300", "进阶套餐", "300", "40", 2),
            packageOf("500", "畅玩套餐", "500", "100", 3)
    );
    @Autowired
    private org.springframework.context.ApplicationEventPublisher mediaEvents;
    @Autowired(required = false)
    private ContentConfigService contentConfigService;

    private final RedisService redisService;
    private final ObjectMapper objectMapper;

    private final java.util.Optional<InstanceWebUrls.Source> domainSource;

    @Override
    public InstanceWebUrls currentWebUrls() {
        return domainSource.map(InstanceWebUrls.Source::currentWebUrls).orElse(InstanceWebUrls.NONE);
    }

    @Value("${wx.pay.enabled:false}")
    private boolean wxPayEnabledFallback;

    @Override
    public List<SysConfig> listAdminSettings() {
        return AdminConfigProjection.read(this, wxPayEnabledFallback);
    }

    @Override
    public List<RechargePackage> listAdminRechargePackages() {
        return getRechargePackages(false);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateAdminSetting(SysConfig setting) {
        new ConfigEdits(this).apply(setting);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean applyAdminBatch(List<SysConfig> settings) {
        return new ConfigEdits(this).applyBatch(settings);
    }

    @Override
    public String getConfigValue(String key) {
        String cached = redisService.getCacheObject(CACHE_PREFIX + key);
        if (cached != null) return cached;
        SysConfig config = getOne(new LambdaQueryWrapper<SysConfig>().eq(SysConfig::getConfigKey, key));
        if (config != null) {
            redisService.setCacheObject(CACHE_PREFIX + key, config.getConfigValue(), 1L, TimeUnit.HOURS);
            return config.getConfigValue();
        }
        return null;
    }

    @Override
    public String getConfigValue(String key, String defaultValue) {
        String val = getConfigValue(key);
        return val != null ? val : defaultValue;
    }

    @Override
    public void evictCache(String key) {
        if (key != null && !key.isBlank()) redisService.deleteObject(CACHE_PREFIX + key);
    }

    /** 缺失或无法解析时使用默认套餐；公开读取还要排除停用项。 */
    @Override
    public List<RechargePackage> getRechargePackages(boolean activeOnly) {
        String json = getConfigValue(RECHARGE_PACKAGES_KEY);
        List<RechargePackage> packages;
        try {
            packages = json == null || json.isBlank()
                    ? copyDefaults()
                    : objectMapper.readValue(json, objectMapper.getTypeFactory()
                            .constructCollectionType(List.class, RechargePackage.class));
        } catch (Exception e) {
            packages = copyDefaults();
        }
        packages = packages == null ? new ArrayList<>() : packages;
        packages.removeIf(item -> item == null || item.getAmount() == null
                || item.getAmount().compareTo(BigDecimal.ZERO) <= 0
                || item.getBonus() == null || item.getBonus().compareTo(BigDecimal.ZERO) < 0);
        packages.sort(Comparator.comparing(RechargePackage::getSort,
                Comparator.nullsLast(Integer::compareTo)).thenComparing(RechargePackage::getAmount));
        if (activeOnly) packages.removeIf(item -> !Boolean.TRUE.equals(item.getEnabled()));
        Map<String, RechargePackageEffectCodec.EffectMeta> effects = loadPackageEffects();
        int total = packages.size();
        for (int i = 0; i < total; i++) {
            RechargePackage pkg = packages.get(i);
            RechargePackageEffectCodec.EffectMeta meta = pkg.getId() == null ? null : effects.get(pkg.getId());
            String rawPreset = meta != null && meta.effectPreset() != null && !meta.effectPreset().isBlank()
                    ? meta.effectPreset() : pkg.getEffectPreset();
            pkg.setEffectPreset(RechargePackageEffectCodec.normalizePreset(rawPreset, i, total));
            pkg.setBadgeText(meta != null ? RechargePackageEffectCodec.normalizeText(meta.badgeText(), RechargePackageEffectCodec.MAX_BADGE_LENGTH)
                    : RechargePackageEffectCodec.normalizeText(pkg.getBadgeText(), RechargePackageEffectCodec.MAX_BADGE_LENGTH));
            pkg.setSubtitle(meta != null ? RechargePackageEffectCodec.normalizeText(meta.subtitle(), RechargePackageEffectCodec.MAX_SUBTITLE_LENGTH)
                    : RechargePackageEffectCodec.normalizeText(pkg.getSubtitle(), RechargePackageEffectCodec.MAX_SUBTITLE_LENGTH));
            String rawCss = meta != null ? meta.customCss() : pkg.getCustomCss();
            try {
                pkg.setCustomCss(RechargePackageEffectCodec.sanitizeCss(rawCss));
            } catch (IllegalArgumentException ignored) {
                pkg.setCustomCss("");
            }
        }
        return packages;
    }

    @Override
    public void saveRechargePackages(List<RechargePackage> packages) {
        if (packages == null) throw new IllegalArgumentException("充值套餐不能为空");
        Set<String> ids = new HashSet<>();
        List<RechargePackage> coreList = new ArrayList<>();
        Map<String, RechargePackageEffectCodec.EffectMeta> effects = new LinkedHashMap<>();
        int total = packages.size();
        for (int i = 0; i < total; i++) {
            RechargePackage item = packages.get(i);
            if (item == null || item.getAmount() == null
                    || item.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("充值金额必须大于0");
            }
            if (item.getBonus() == null || item.getBonus().compareTo(BigDecimal.ZERO) < 0) {
                throw new IllegalArgumentException("赠送金额不能小于0");
            }
            String id = item.getId();
            if (id == null || id.isBlank()) id = UUID.randomUUID().toString().replace("-", "");
            if (!ids.add(id)) throw new IllegalArgumentException("充值套餐ID不能重复");
            item.setId(id);
            if (item.getEnabled() == null) item.setEnabled(true);
            if (item.getSort() == null) item.setSort(coreList.size() + 1);
            if (item.getName() == null || item.getName().isBlank()) item.setName("余额充值套餐");
            String preset = RechargePackageEffectCodec.normalizePreset(item.getEffectPreset(), i, total);
            String badge = RechargePackageEffectCodec.normalizeText(item.getBadgeText(), RechargePackageEffectCodec.MAX_BADGE_LENGTH);
            String subtitle = RechargePackageEffectCodec.normalizeText(item.getSubtitle(), RechargePackageEffectCodec.MAX_SUBTITLE_LENGTH);
            String customCss = RechargePackageEffectCodec.sanitizeCss(item.getCustomCss());
            coreList.add(RechargePackageEffectCodec.coreOnly(item));
            effects.put(id, new RechargePackageEffectCodec.EffectMeta(preset, badge, subtitle, customCss));
        }
        try {
            SysConfig config = getOne(new LambdaQueryWrapper<SysConfig>()
                    .eq(SysConfig::getConfigKey, RECHARGE_PACKAGES_KEY));
            if (config == null) {
                config = new SysConfig();
                config.setConfigKey(RECHARGE_PACKAGES_KEY);
                config.setConfigName("余额充值套餐");
                config.setValueType("json");
                config.setConfigGroup("余额配置");
                config.setRemark("配置用户充值金额及赠送余额，单位：元");
                config.setCreatedAt(LocalDateTime.now());
            }
            String coreJson = objectMapper.writeValueAsString(coreList);
            if (coreJson.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 512) {
                throw new IllegalArgumentException("套餐核心配置不能超过 512 字节，请缩短名称或减少套餐数量");
            }
            config.setConfigValue(coreJson);
            config.setUpdatedAt(LocalDateTime.now());
            if (config.getId() == null) save(config); else updateById(config);
            savePackageEffects(effects);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("充值套餐配置格式错误", e);
        }
    }

    private Map<String, RechargePackageEffectCodec.EffectMeta> loadPackageEffects() {
        if (contentConfigService == null) return Map.of();
        try {
            String cached = redisService.getCacheObject(EFFECTS_CACHE_KEY);
            String json = cached;
            if (json == null) {
                ContentConfig row = contentConfigService.getOne(new LambdaQueryWrapper<ContentConfig>()
                        .eq(ContentConfig::getConfigKey, RechargePackageEffectCodec.EFFECTS_CONTENT_KEY));
                json = row == null || row.getConfigValue() == null ? "" : row.getConfigValue();
                redisService.setCacheObject(EFFECTS_CACHE_KEY, json, 10L, TimeUnit.MINUTES);
            }
            if (json.isBlank()) return Map.of();
            Map<String, RechargePackageEffectCodec.EffectMeta> effects =
                    objectMapper.readValue(json, new TypeReference<>() {});
            return effects == null ? Map.of() : effects;
        } catch (Exception ignored) {
            return Map.of();
        }
    }

    private void savePackageEffects(Map<String, RechargePackageEffectCodec.EffectMeta> effects) throws JsonProcessingException {
        if (contentConfigService == null) return;
        String json = objectMapper.writeValueAsString(effects);
        ContentConfig row = contentConfigService.getOne(new LambdaQueryWrapper<ContentConfig>()
                .eq(ContentConfig::getConfigKey, RechargePackageEffectCodec.EFFECTS_CONTENT_KEY));
        if (row == null) {
            row = new ContentConfig();
            row.setConfigKey(RechargePackageEffectCodec.EFFECTS_CONTENT_KEY);
            row.setConfigValue(json);
            row.setRemark("余额充值套餐视觉档位与自定义特效配置（系统内部维护）");
            contentConfigService.save(row);
        } else {
            row.setConfigValue(json);
            contentConfigService.updateById(row);
        }
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() {
                            evictCache(RECHARGE_PACKAGES_KEY);
                            redisService.deleteObject(EFFECTS_CACHE_KEY);
                        }
                    });
        } else {
            evictCache(RECHARGE_PACKAGES_KEY);
            redisService.deleteObject(EFFECTS_CACHE_KEY);
        }
    }

    private List<RechargePackage> copyDefaults() {
        return objectMapper.convertValue(DEFAULT_RECHARGE_PACKAGES,
                objectMapper.getTypeFactory().constructCollectionType(List.class, RechargePackage.class));
    }

    private static RechargePackage packageOf(String id, String name, String amount, String bonus, int sort) {
        RechargePackage item = new RechargePackage();
        item.setId(id);
        item.setName(name);
        item.setAmount(new BigDecimal(amount));
        item.setBonus(new BigDecimal(bonus));
        item.setEnabled(true);
        item.setSort(sort);
        return item;
    }

    @Override
    public boolean updateById(SysConfig entity) {
        SysConfig old = entity.getId() == null || (entity.getConfigKey() != null && entity.getConfigValue() == null)
                ? null : getById(entity.getId());
        if (entity.getConfigKey() == null && old != null) entity.setConfigKey(old.getConfigKey());
        boolean ok = super.updateById(entity);
        if (ok && entity.getConfigKey() != null) {
            redisService.deleteObject(CACHE_PREFIX + entity.getConfigKey());
            if (old != null && entity.getConfigValue() != null && old.getConfigValue() != null
                    && old.getConfigValue().contains("/file/"))
                PublicImageEvents.detached(mediaEvents, PublicImageEvents.fields(old.getConfigValue()),
                        PublicImageEvents.fields(entity.getConfigValue()));
        }
        return ok;
    }

    @Override
    public boolean updateBatchById(java.util.Collection<SysConfig> entityList) {
        boolean ok = super.updateBatchById(entityList);
        if (ok) {
            for (SysConfig entity : entityList) {
                if (entity.getConfigKey() == null && entity.getId() != null) {
                    SysConfig old = getById(entity.getId());
                    if (old != null) entity.setConfigKey(old.getConfigKey());
                }
                if (entity.getConfigKey() != null) {
                    redisService.deleteObject(CACHE_PREFIX + entity.getConfigKey());
                }
            }
        }
        return ok;
    }
}
