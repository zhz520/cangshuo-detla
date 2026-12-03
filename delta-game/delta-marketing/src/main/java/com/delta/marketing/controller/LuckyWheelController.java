package com.delta.marketing.controller;

import static com.delta.marketing.wheel.LuckyWheelModels.*;

import com.delta.common.domain.R;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.marketing.wheel.LuckyWheelService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/user/lucky-wheel")
@PreAuthorize("hasRole('USER')")
@RequiredArgsConstructor
public class LuckyWheelController {
    private final LuckyWheelService wheel;

    @GetMapping("/orders/{orderId}")
    public R<OrderWheel> order(@PathVariable long orderId) {
        return R.ok(wheel.forOrder(orderId, SecurityUtils.getUserId()));
    }

    @PostMapping("/orders/{orderId}/draw")
    public R<DrawResult> draw(@PathVariable long orderId) {
        return R.ok(wheel.draw(orderId, SecurityUtils.getUserId()));
    }

    @GetMapping("/records")
    public R<List<CustomerRecord>> records(@RequestParam(required = false) Long beforeId,
                                           @RequestParam(defaultValue = "50") int size) {
        return R.ok(wheel.customerRecords(SecurityUtils.getUserId(), beforeId, size));
    }
}
