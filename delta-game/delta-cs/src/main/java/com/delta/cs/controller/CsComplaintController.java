package com.delta.cs.controller;

import com.delta.cs.service.CsComplaintWorkflow;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.annotation.OpLog;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.common.customer.CsRoutingService;
import com.delta.order.entity.Complaint;
import com.delta.order.service.ComplaintService;
import com.delta.order.dto.ComplaintDetailVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDateTime;

@RestController
@RequestMapping("/cs/complaint")
@RequiredArgsConstructor
public class CsComplaintController {
    private final CsComplaintWorkflow workflow;
    private final ComplaintService complaintService;
    private final CsRoutingService csRouting;

    /**
     * 客服代用户创建投诉工单
     */
    @OpLog(module = "complaint", operation = "创建投诉工单")
    @PostMapping("/create")
    public R<Void> create(@RequestBody Complaint complaint) {
        return workflow.create(complaint);
    }

    /**
     * 投诉详情
     */
    @GetMapping("/{id}")
    public R<ComplaintDetailVO> detail(@PathVariable Long id) {
        Complaint c = complaintService.getById(id);
        if (c == null) return R.fail("投诉不存在");
        csRouting.assertCsCanHandleOrder(c.getOrderId(), SecurityUtils.getUserId());
        if (c.getCsReadAt() == null) {
            c.setCsReadAt(LocalDateTime.now());
            complaintService.updateById(c);
        }

        return R.ok(complaintService.getDetail(c));
    }

    /**
     * 客服受理投诉：设置状态为PROCESSING（处理中）
     * H5端发送 JSON body: { remark: '...' }
     * MP端发送 JSON body: { remark: '...' }
     */
    @OpLog(module = "complaint", operation = "受理投诉")
    @PutMapping("/{id}/process")
    public R<Void> process(@PathVariable Long id, @RequestBody(required = false) java.util.Map<String, String> body) {
        return workflow.process(id);
    }

    @GetMapping("/list")
    public R<Page<Complaint>> list(PageQuery query, @RequestParam(required = false) Long taskId, @RequestParam(value = "status", required = false) String status) {
        LambdaQueryWrapper<Complaint> wrapper = new LambdaQueryWrapper<Complaint>()
                .apply("order_id IN (SELECT id FROM `order` WHERE cs_id = {0} OR cs_id IS NULL)", SecurityUtils.getUserId())
                .eq(taskId != null, Complaint::getId, taskId)
                .orderByDesc(Complaint::getCreatedAt);
        // status 为空字符串时不作为筛选条件
        if (status != null && !status.isEmpty()) {
            wrapper.eq(Complaint::getStatus, status);
        }
        Page<Complaint> page = complaintService.page(new Page<>(query.getPageNum(), query.getPageSize()), wrapper);
        return R.ok(page);
    }

    /**
     * 仲裁处理：根据结果执行退款/确认/重做/处罚
     */
    @OpLog(module = "complaint", operation = "仲裁处理")
    @PutMapping("/{id}/resolve")
    public R<Void> resolve(@PathVariable Long id, @RequestBody Complaint complaint) {
        return workflow.resolve(id, complaint);
    }

}
