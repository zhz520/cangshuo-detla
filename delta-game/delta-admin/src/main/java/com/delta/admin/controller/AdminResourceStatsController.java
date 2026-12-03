package com.delta.admin.controller;

import com.delta.admin.runtime.TenantResourceStats;
import com.delta.common.domain.R;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin/system")
@RequiredArgsConstructor
public class AdminResourceStatsController {
    private final TenantResourceStats stats;

    @GetMapping("/resource-stats")
    @PreAuthorize("hasRole('ADMIN')")
    public R<TenantResourceStats.Summary> current(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return R.ok(stats.current());
    }
}
