package com.delta.system.controller;

import com.delta.common.annotation.OpLog;
import com.delta.common.domain.R;
import com.delta.system.dto.RechargePackage;
import com.delta.system.entity.SysConfig;
import com.delta.system.service.PublicSiteSettings;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/system/config")
@RequiredArgsConstructor
public class SysConfigController {
    private final SysConfigService sysConfigService;

    @GetMapping("/list")
    public R<List<SysConfig>> list() {
        return R.ok(sysConfigService.listAdminSettings());
    }

    @PutMapping
    public R<Void> update(@RequestBody SysConfig config) {
        sysConfigService.updateAdminSetting(config);
        return R.ok();
    }

    @OpLog(module = "system", operation = "修改系统配置")
    @PutMapping("/batch")
    public R<Void> batchUpdate(@RequestBody List<SysConfig> configs) {
        return sysConfigService.applyAdminBatch(configs) ? R.ok() : R.fail(400, "配置数量无效");
    }

    @GetMapping("/recharge-packages")
    public R<List<RechargePackage>> rechargePackages() {
        return R.ok(sysConfigService.listAdminRechargePackages());
    }

    @PutMapping("/recharge-packages")
    @OpLog(module = "system", operation = "修改余额充值套餐")
    public R<Void> updateRechargePackages(@RequestBody List<RechargePackage> packages) {
        try {
            sysConfigService.saveRechargePackages(packages);
            return R.ok();
        } catch (IllegalArgumentException e) {
            return R.fail(e.getMessage());
        }
    }

    @GetMapping("/site")
    public R<Map<String, String>> getSiteConfig() {
        return R.ok(PublicSiteSettings.read(sysConfigService));
    }
}
