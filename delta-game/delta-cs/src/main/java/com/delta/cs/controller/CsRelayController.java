package com.delta.cs.controller;

import com.delta.cs.service.CsRelayReviewService;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.annotation.OpLog;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.order.entity.OrderRelayRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.Map;

@RestController
@RequestMapping("/cs/relay")
@RequiredArgsConstructor
public class CsRelayController {
    private final CsRelayReviewService workflow;

    @GetMapping("/list")
    public R<Page<OrderRelayRequest>> list(PageQuery query, @RequestParam(required = false) Long taskId,
                                            @RequestParam(value = "status", required = false) String status) {
        return R.ok(workflow.list(query, taskId, status));
    }

    @OpLog(module = "relay", operation = "审核通过接力申请")
    @PreAuthorize("hasAnyRole('ADMIN','CS') and @staffPermissions.allowed('order.manage')")
    @PostMapping("/{id}/approve")
    public R<Void> approve(@PathVariable Long id, @RequestBody Map<String, Long> body) {
        return workflow.approve(id, body);
    }

    @OpLog(module = "relay", operation = "拒绝接力申请")
    @PreAuthorize("hasAnyRole('ADMIN','CS') and @staffPermissions.allowed('order.manage')")
    @PostMapping("/{id}/reject")
    public R<Void> reject(@PathVariable Long id, @RequestBody(required = false) Map<String, String> body) {
        return workflow.reject(id, body);
    }
}
