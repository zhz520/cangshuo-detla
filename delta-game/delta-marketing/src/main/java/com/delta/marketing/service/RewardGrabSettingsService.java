package com.delta.marketing.service;

import com.delta.system.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class RewardGrabSettingsService {
    private final RewardGrabRulesService rules;
    private final FeatureAuditService audit;

    @Transactional(rollbackFor = Exception.class)
    public void save(RewardGrabRulesService.Rules value) {
        var before = rules.get();
        rules.save(value);
        audit.record("修改打赏与抢单验证设置", null, before, value);
    }
}
