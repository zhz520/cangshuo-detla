package com.delta.reporting.ops;

import com.delta.common.domain.R;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

@RestController
@RequestMapping("/admin/ops-analytics")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class OpsAnalyticsController {
    private final OpsAnalyticsService reports;

    @GetMapping("/customers")
    @PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('finance.read')")
    public R<Map<String, Object>> customers(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(defaultValue = "day") String granularity) {
        return R.ok(reports.customers(startDate, endDate, page, pageSize, granularity));
    }

    @GetMapping("/coupons")
    @PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('finance.read')")
    public R<Map<String, Object>> coupons(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) Long templateId) {
        return R.ok(reports.coupons(startDate, endDate, page, pageSize, templateId));
    }

    @GetMapping("/refunds")
    @PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('finance.read')")
    public R<Map<String, Object>> refunds(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(defaultValue = "count") String sort) {
        return R.ok(reports.refunds(startDate, endDate, page, pageSize, sort));
    }
}
