package com.delta.order.controller;

import com.delta.common.domain.R;
import com.delta.common.security.service.RateLimitService;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.order.service.OrderBatchService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/order/batch")
@RequiredArgsConstructor
public class OrderBatchController {
    private final OrderBatchService batchService;
    private final RateLimitService limits;

    @PostMapping("/quote")
    public R<OrderBatchService.BatchQuoteResponse> quote(
            @Valid @RequestBody OrderBatchService.BatchQuoteRequest request,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store, private");
        return R.ok(batchService.quote(SecurityUtils.getUserId(), request));
    }

    @PostMapping
    public R<OrderBatchService.BatchDetail> create(@Valid @RequestBody OrderBatchService.CreateBatchRequest request) {
        Long userId = SecurityUtils.getUserId();
        limits.check("order-batch-create:" + userId, 10, 60);
        return R.ok(batchService.create(userId, request));
    }

    @GetMapping("/{batchNo}")
    public R<OrderBatchService.BatchDetail> detail(@PathVariable String batchNo, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store, private");
        return R.ok(batchService.detail(batchNo, SecurityUtils.getUserId()));
    }
}
