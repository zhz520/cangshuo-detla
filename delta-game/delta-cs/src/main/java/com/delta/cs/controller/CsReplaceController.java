package com.delta.cs.controller;

import com.delta.cs.service.CsReplacementReviewService;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.annotation.OpLog;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.order.entity.PlayerReplaceRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;

@RestController
@RequestMapping("/cs/replace")
@RequiredArgsConstructor
public class CsReplaceController {
    private final CsReplacementReviewService workflow;

    @GetMapping("/list")
    public R<Page<PlayerReplaceRequest>> list(PageQuery query, @RequestParam(required = false) Long taskId,
                                               @RequestParam(value = "status", required = false) String status) {
        return R.ok(workflow.list(query, taskId, status));
    }

    @OpLog(module = "order", operation = "同意换人")
    @PreAuthorize("hasAnyRole('ADMIN','CS') and @staffPermissions.allowed('order.manage')")
    @PutMapping("/{id}/approve")
    public R<Void> approve(@PathVariable Long id, @RequestBody(required = false) CsReplacementReviewService.Approval body) {
        return workflow.approve(id, body);
    }

    @OpLog(module = "order", operation = "拒绝换人")
    @PreAuthorize("hasAnyRole('ADMIN','CS') and @staffPermissions.allowed('order.manage')")
    @PutMapping("/{id}/reject")
    public R<Void> reject(@PathVariable Long id, @RequestBody(required = false) java.util.Map<String, String> body) {
        return workflow.reject(id, body);
    }
}
