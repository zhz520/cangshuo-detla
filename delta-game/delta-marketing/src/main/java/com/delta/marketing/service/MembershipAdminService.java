package com.delta.marketing.service;

import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.exception.BusinessException;
import com.delta.common.file.service.FileService;
import com.delta.common.membership.MembershipTierRules;
import com.delta.common.security.service.RateLimitService;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.common.tenant.TenantContext;
import com.delta.system.entity.SysConfig;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class MembershipAdminService {
    private static final String ENABLED_KEY = "membership.enabled";
    private static final String TIERS_KEY = "membership.tiers";

    private static final int MAX_ICON_BYTES = 2 * 1024 * 1024;
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};
    private static final byte[] JPEG_SIGNATURE = {(byte) 0xff, (byte) 0xd8, (byte) 0xff};
    private final SysConfigService configs;
    private final FileService files;
    private final RateLimitService limits;

    public Map<String, Object> current() {
        List<MembershipTierRules.Tier> tiers = MembershipTierRules.parseEditable(
                configs.getConfigValue(TIERS_KEY, MembershipTierRules.DEFAULT_TIERS_JSON));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", "true".equalsIgnoreCase(configs.getConfigValue(ENABLED_KEY, "false")));
        result.put("tiers", MembershipTierRules.withDefaultIcons(tiers));
        result.put("automaticIconCodes", tiers.stream().filter(tier -> tier.iconKey() == null)
                .map(MembershipTierRules.Tier::code).toList());
        return result;
    }

    // 保存开关与等级规则前先核对自定义图标的租户归属。
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> save(boolean enabled, List<?> tiersValue) {
        List<MembershipTierRules.Tier> tiers = MembershipTierRules.parseEditable(JSON.toJSONString(tiersValue));
        for (MembershipTierRules.Tier tier : tiers) {
            if (tier.iconUrl() != null) requireOwnIcon(tier.iconUrl());
        }
        save(ENABLED_KEY, enabled ? "true" : "false", "启用用户会员等级", "boolean", "关闭后停止新增会员权益，既有等级和历史记录保留");
        save(TIERS_KEY, JSON.toJSONString(tiers), "会员等级规则", "json", "按有效净消费成长；minSpend 单位元，discountRate 为 0 到 1 之间的折扣率");
        return current();
    }

    public String uploadIcon(MultipartFile file) throws Exception {
        limits.check("membership-icon-upload:" + SecurityUtils.getUserId(), 30, 60);
        if (file.isEmpty() || file.getSize() > MAX_ICON_BYTES)
            throw new BusinessException(400, "会员图标大小须在 2 MB 以内");

        String name = Objects.toString(file.getOriginalFilename(), "").toLowerCase(Locale.ROOT);
        String mime = Objects.toString(file.getContentType(), "").toLowerCase(Locale.ROOT);
        byte[] signature;
        if (name.endsWith(".png") && mime.equals("image/png")) signature = PNG_SIGNATURE;
        else if ((name.endsWith(".jpg") || name.endsWith(".jpeg")) && mime.equals("image/jpeg")) signature = JPEG_SIGNATURE;
        else throw new BusinessException(400, "请上传 PNG 或 JPG 图片");
        try (var input = file.getInputStream()) {
            if (!Arrays.equals(input.readNBytes(signature.length), signature))
                throw new BusinessException(400, "会员图标内容与文件类型不符");
        }

        // The shared storage performs bounded decoding and re-encoding and namespaces the file by tenant.
        // Strip a configured upload host (e.g. the dev origin), so both apps fetch relative to their current host.
        String icon = URI.create(files.upload(file)).getRawPath();
        requireOwnIcon(icon);
        return icon;
    }

    private void requireOwnIcon(String icon) {
        String tenant = MembershipTierRules.iconTenant(icon);
        if (tenant != null && !tenant.equals(TenantContext.currentIdOrNull()))
            throw new BusinessException(400, "会员图标须属于当前站点");
    }

    private void save(String key, String value, String name, String type, String remark) {
        SysConfig current = configs.getOne(new LambdaQueryWrapper<SysConfig>().eq(SysConfig::getConfigKey, key));
        if (current == null) {
            SysConfig created = new SysConfig();
            created.setConfigKey(key);
            created.setConfigName(name);
            created.setConfigValue(value);
            created.setValueType(type);
            created.setConfigGroup("会员配置");
            created.setRemark(remark);
            configs.save(created);
        } else {
            current.setConfigValue(value);
            configs.updateById(current);
        }
        configs.evictCache(key);
    }
}
