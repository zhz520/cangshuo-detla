package com.delta.admin.controller;

import com.delta.admin.service.UserManagementService;
import com.delta.common.domain.R;
import com.delta.common.exception.BusinessException;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/admin/user")
@RequiredArgsConstructor
public class AdminUserMembershipController {
    private final UserManagementService management;

    public record LevelRequest(@JsonProperty(required = true)
            @Schema(type = "integer", format = "int64", nullable = true) JsonNode manualLevelId) {
        Long value() {
            if (manualLevelId == null || manualLevelId.isNull()) return null;
            if (!manualLevelId.isIntegralNumber() || !manualLevelId.canConvertToLong() || manualLevelId.longValue() <= 0)
                throw new BusinessException(400, "会员等级 ID 无效");
            return manualLevelId.longValue();
        }
    }

    @PreAuthorize("hasRole('ADMIN') and @staffPermissions.canSetCustomerMembership()")
    @GetMapping("/membership-levels")
    public R<List<UserManagementService.LevelOption>> options() {
        return R.ok(management.membershipLevels());
    }

    @PreAuthorize("hasRole('ADMIN') and @staffPermissions.canSetCustomerMembership()")
    @PutMapping("/{id}/membership-level")
    public R<Void> setLevel(@PathVariable long id, @RequestBody LevelRequest body) {
        management.setMembershipLevel(id, body.value());
        return R.ok();
    }

    @ExceptionHandler(AccessDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public R<Void> forbidden() { return R.fail(403, "无权限设置会员等级"); }
}
