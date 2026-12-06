package com.delta.admin.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.domain.R;
import com.delta.player.entity.*;
import com.delta.player.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PlayerLevelMaintenance {
    private final PlayerLevelService levels;
    private final com.delta.system.service.FeatureAuditService featureAudit;

    @Transactional(rollbackFor = Exception.class)
    public R<PlayerLevel> save(Integer id, String name, Integer sortOrder, Integer status, Integer grabCaptchaRequired,
                               java.math.BigDecimal priceIncreaseRate, java.math.BigDecimal withdrawDepositAmount) {
        return save(id, name, sortOrder, status, grabCaptchaRequired, priceIncreaseRate, withdrawDepositAmount, null, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public R<PlayerLevel> save(Integer id, String name, Integer sortOrder, Integer status, Integer grabCaptchaRequired,
                               java.math.BigDecimal priceIncreaseRate, java.math.BigDecimal withdrawDepositAmount,
                               String iconPreset, String iconUrl) {
        if(id!=null&&levels.getById(id)==null) return R.fail(404,"分类不存在");
        if(id==null&&levels.count()>=50) return R.fail(400,"最多设置50个等级分类");
        name=name.trim();
        if(levels.count(new LambdaQueryWrapper<PlayerLevel>().eq(PlayerLevel::getName,name).ne(id!=null,PlayerLevel::getId,id))>0) return R.fail(400,"分类名称已存在");
        PlayerLevelIconCodec.IconMeta normalizedIcon = (iconPreset != null || iconUrl != null)
                ? PlayerLevelIconCodec.normalize(iconPreset, iconUrl) : null;
        PlayerLevel level=new PlayerLevel();level.setId(id);level.setName(name);level.setSortOrder(sortOrder);level.setStatus(status);
        level.setGrabCaptchaRequired(grabCaptchaRequired==null?(id==null?1:levels.getById(id).getGrabCaptchaRequired()):grabCaptchaRequired);
        PlayerLevel before=id==null?null:levels.getById(id);
        level.setPriceIncreaseRate(priceIncreaseRate!=null?priceIncreaseRate:
                before==null?java.math.BigDecimal.ZERO:before.getPriceIncreaseRate());
        level.setWithdrawDepositAmount(withdrawDepositAmount!=null?withdrawDepositAmount:
                before==null?java.math.BigDecimal.ZERO:before.getWithdrawDepositAmount());
        levels.saveOrUpdate(level);
        if (normalizedIcon != null) {
            levels.saveIcon(level.getId(), normalizedIcon.iconPreset(), normalizedIcon.iconUrl());
            level.setIconPreset(normalizedIcon.iconPreset());
            level.setIconUrl(normalizedIcon.iconUrl());
        } else {
            var existing = levels.iconOf(level.getId());
            level.setIconPreset(existing == null ? "" : existing.iconPreset());
            level.setIconUrl(existing == null ? "" : existing.iconUrl());
        }
        featureAudit.record("修改打手等级验证规则",level.getId().longValue(),before,level);return R.ok(level);
    }
}
