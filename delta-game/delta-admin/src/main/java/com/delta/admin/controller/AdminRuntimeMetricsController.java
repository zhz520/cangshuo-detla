package com.delta.admin.controller;

import com.delta.admin.runtime.RuntimeOperatorMetrics;
import com.delta.common.domain.R;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin/operations")
@RequiredArgsConstructor
public class AdminRuntimeMetricsController {
    private final RuntimeOperatorMetrics metrics;

    @GetMapping("/runtime")
    @PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('system.manage')")
    public R<RuntimeOperatorMetrics.OperatorRuntimeSummary> runtime(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return R.ok(metrics.inspect());
    }
}
