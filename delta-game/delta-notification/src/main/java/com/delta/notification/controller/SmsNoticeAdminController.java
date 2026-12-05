package com.delta.notification.controller;

import com.delta.common.annotation.OpLog;
import com.delta.common.domain.R;
import com.delta.notification.service.SmsNoticeService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN') and @staffPermissions.canAccessSmsRecords()")
public class SmsNoticeAdminController {
    private final SmsNoticeService service;

    @GetMapping("/admin/sms/notifications")
    public R<List<Map<String, Object>>> smsNotices() {
        return R.ok(service.smsQueue());
    }

    @PostMapping("/admin/sms/notifications/{id}/retry")
    @OpLog(module = "sms", operation = "重试业务短信通知")
    public R<Void> retrySms(@PathVariable String id) {
        service.retrySms(id);
        return R.ok();
    }
}
