package com.delta.marketing.service;

import com.delta.common.exception.BusinessException;
import com.delta.common.security.service.StaffPermissions;
import com.delta.common.security.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class GrabRiskAccess {
    private final StaffPermissions permissions;

    // 风控复核与白名单只向有系统权限的管理员开放；演示账号不可写入。
    public long require(boolean write) {
        if (!"ADMIN".equals(SecurityUtils.getUserType())) throw new BusinessException(403, "仅限管理员");
        long id = SecurityUtils.getUserId();
        var grants = permissions.forStaff(id, "ADMIN");
        if (!(grants.contains("*") || grants.contains("system.manage")) || (write && grants.contains("demo.read")))
            throw new BusinessException(403, "当前角色不可执行此操作");
        return id;
    }
}
