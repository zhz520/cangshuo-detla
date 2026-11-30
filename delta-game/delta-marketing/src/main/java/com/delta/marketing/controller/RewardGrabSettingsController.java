package com.delta.marketing.controller;

import com.delta.marketing.service.RewardGrabSettingsService;
import com.delta.common.domain.R;
import com.delta.system.service.RewardGrabRulesService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.*;

@RestController
@Import(RewardGrabSettingsService.class)
@RequestMapping("/admin/reward-grab/settings")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class RewardGrabSettingsController {
    private final RewardGrabSettingsService settings;
    private final RewardGrabRulesService rules;
    @GetMapping public R<RewardGrabRulesService.Rules> get() {return R.ok(rules.get());}
    @PutMapping
    public R<Void> save(@Valid @RequestBody RewardGrabRulesService.Rules value) {
        settings.save(value);
        return R.ok();
    }
}
