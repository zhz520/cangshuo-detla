package com.delta.system.controller;

import com.delta.common.annotation.OpLog;
import com.delta.common.domain.R;
import com.delta.system.dto.RechargePackage;
import com.delta.system.entity.SysConfig;
import com.delta.system.service.PublicSiteSettings;
import com.delta.system.service.SysConfigService;
import com.delta.system.service.config.InstanceWebUrls.InvalidUrl;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** 区分管理端设置编辑和用户端公开站点配置；站点接口只返回专用投影。 */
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
    public R<Void> update(@RequestBody SysConfig config, HttpServletResponse response) {
        try {
            sysConfigService.updateAdminSetting(config);
            return R.ok();
        } catch (InvalidUrl error) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return R.fail(400, error.getMessage());
        }
    }

    @OpLog(module = "system", operation = "修改系统配置")
    @PutMapping("/batch")
    public R<Void> batchUpdate(@RequestBody List<SysConfig> configs, HttpServletResponse response) {
        try {
            return sysConfigService.applyAdminBatch(configs) ? R.ok() : R.fail(400, "配置数量无效");
        } catch (InvalidUrl error) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return R.fail(400, error.getMessage());
        }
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

    /** 首页准入只依赖一个开关，完整站点投影及支付就绪状态仍由原接口返回。 */
    @GetMapping(value = "/site", params = "view=age-confirmation")
    public ResponseEntity<R<Map<String, String>>> getAgeConfirmation() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(R.ok(PublicSiteSettings.readAgePolicy(sysConfigService)));
    }

    @GetMapping("/site")
    public R<Map<String, String>> getSiteConfig() {
        return R.ok(PublicSiteSettings.read(sysConfigService));
    }
}
