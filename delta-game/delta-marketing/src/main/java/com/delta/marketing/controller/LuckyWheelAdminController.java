package com.delta.marketing.controller;

import static com.delta.marketing.wheel.LuckyWheelModels.*;

import com.delta.common.annotation.OpLog;
import com.delta.common.domain.R;
import com.delta.common.exception.BusinessException;
import com.delta.common.security.service.StaffPermissions;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.marketing.wheel.LuckyWheelService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/admin/lucky-wheel")
@PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('system.manage')")
@RequiredArgsConstructor
public class LuckyWheelAdminController {
    private final LuckyWheelService wheel;
    private final StaffPermissions permissions;

    @GetMapping("/activities")
    public R<List<Activity>> activities(@RequestParam(required = false) Long beforeId,
                                        @RequestParam(defaultValue = "100") int size) {
        return R.ok(wheel.activities(beforeId, size));
    }

    @PostMapping("/activities")
    @OpLog(module = "marketing", operation = "创建转盘活动")
    public R<Activity> create(@RequestBody ActivityInput body) {
        operator();
        return R.ok(wheel.save(null, body));
    }

    @PutMapping("/activities/{id}")
    @OpLog(module = "marketing", operation = "修改转盘活动")
    public R<Activity> update(@PathVariable long id, @RequestBody ActivityInput body) {
        operator();
        return R.ok(wheel.save(id, body));
    }

    @GetMapping("/records")
    public R<List<WinningRecord>> records(@RequestParam(required = false) Long activityId,
                                          @RequestParam(required = false) Long beforeId,
                                          @RequestParam(defaultValue = "50") int size) {
        return R.ok(wheel.records(activityId, beforeId, size));
    }

    @PostMapping("/records/{id}/fulfill")
    @OpLog(module = "marketing", operation = "核销转盘实物奖品")
    public R<WinningRecord> fulfill(@PathVariable long id) {
        return R.ok(wheel.fulfill(id, operator()));
    }

    private long operator() {
        long id = SecurityUtils.getUserId();
        if (permissions.forStaff(id, "ADMIN").contains("demo.read"))
            throw new BusinessException(403, "演示账号不可修改转盘活动或核销奖品");
        return id;
    }
}
