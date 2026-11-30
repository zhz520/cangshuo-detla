package com.delta.admin.service;

import com.delta.common.domain.R;
import com.delta.player.service.PlayerDepositService;
import com.delta.player.entity.Player;
import com.delta.player.service.PlayerService;
import com.delta.player.service.PlayerLevelService;
import com.delta.player.dto.PlayerAdminUpdateRequest;
import lombok.RequiredArgsConstructor;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AdminPlayerProfileCommands {
    private final PlayerService playerService;
    private final PlayerLevelService levelService;
    private final com.delta.system.service.FeatureAuditService featureAudit;
    private final PlayerDepositService playerDeposits;

    @Transactional(rollbackFor = Exception.class)
    public R<PlayerDepositService.Summary> setDepositAmount(Long id, BigDecimal amount) {
        if (playerService.getById(id) == null) return R.fail(404, "打手不存在");
        if (amount != null) {
            if (amount.signum() < 0 || amount.compareTo(new BigDecimal("1000000")) > 0)
                return R.fail(400, "单独押金须在 0 至 1000000 元之间");
            amount = amount.setScale(2, RoundingMode.HALF_UP);
        }
        return R.ok(playerDeposits.setOverrideAmount(id, amount));
    }

    @Transactional(rollbackFor = Exception.class)
    public R<Void> updatePlayer(Long id, PlayerAdminUpdateRequest body) {
        if(playerService.getById(id)==null) return R.fail(404,"打手不存在");
        if(body.getNickname()!=null && body.getNickname().trim().isEmpty()) return R.fail(400,"昵称不能为空");
        if(body.getLevel()!=null&&levelService.getById(body.getLevel())==null) return R.fail(400,"等级分类不存在");
        Player p = new Player();
        p.setId(id);
        body.applyTo(p);
        p.setRealName(body.getRealName());
        p.setLevel(body.getLevel());
        p.setGrabCaptchaOverride(body.getGrabCaptchaOverride());
        p.setPriceIncreaseRate(body.getPriceIncreaseRate());
        Player before=playerService.getById(id);
        playerService.updateById(p);
        featureAudit.record("修改打手涨价比例",id,
                before.getPriceIncreaseRate()==null?new java.math.BigDecimal("-1"):before.getPriceIncreaseRate(),
                p.getPriceIncreaseRate()==null?before.getPriceIncreaseRate():p.getPriceIncreaseRate());
        featureAudit.record("修改打手等级及验证覆盖",id,
                java.util.Map.of("level",before.getLevel()==null?1:before.getLevel(),"grabCaptchaOverride",before.getGrabCaptchaOverride()==null?-1:before.getGrabCaptchaOverride()),
                java.util.Map.of("level",p.getLevel()==null?(before.getLevel()==null?1:before.getLevel()):p.getLevel(),"grabCaptchaOverride",p.getGrabCaptchaOverride()==null?(before.getGrabCaptchaOverride()==null?-1:before.getGrabCaptchaOverride()):p.getGrabCaptchaOverride()));
        return R.ok();
    }
}
