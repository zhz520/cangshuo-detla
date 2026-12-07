package com.delta.common.security.service;

import com.alibaba.fastjson2.JSON;
import com.delta.common.exception.BusinessException;
import com.delta.common.security.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

/** 后台权限以启用中的员工角色授权为准，不仅凭 Token 中的管理员或客服身份。 */
@Service("staffPermissions")
@RequiredArgsConstructor
public class StaffPermissions {
    private final JdbcTemplate jdbc;
    public List<String> forStaff(Long id,String baseRole) {
        var rows=jdbc.queryForList("SELECT r.permissions FROM staff_role r WHERE r.enabled=1 AND r.code=COALESCE((SELECT role_code FROM staff_role_member WHERE admin_id=?),?)",id,baseRole);
        return rows.isEmpty()?List.of():JSON.parseArray((String)rows.get(0).get("permissions"),String.class);
    }
    public boolean allowed(String permission) {
        String type=SecurityUtils.getUserType();
        if(!Set.of("ADMIN","CS").contains(type))return false;
        var granted=forStaff(SecurityUtils.getUserId(),type);
        if (granted.contains("demo.read") && ("order.manage".equals(permission) || "order.refund".equals(permission)))
            return false;
        // Refund is an explicit grant even for roles with all other permissions.
        return granted.contains(permission)||(!"order.refund".equals(permission)&&granted.contains("*"));
    }
    /** 会员等级人工调整仅开放给有用户管理权限的非演示管理员。 */
    public boolean canSetCustomerMembership() {
        if (!"ADMIN".equals(SecurityUtils.getUserType())) return false;
        var grants = forStaff(SecurityUtils.getUserId(), "ADMIN");
        return !grants.contains("demo.read") && (grants.contains("*") || grants.contains("user.manage"));
    }

    /** SMS records contain real recipient and receipt data, including on read-only routes. */
    public boolean canAccessSmsRecords() {
        if (!"ADMIN".equals(SecurityUtils.getUserType())) return false;
        var grants = forStaff(SecurityUtils.getUserId(), "ADMIN");
        return !grants.contains("demo.read") && (grants.contains("*") || grants.contains("system.manage"));
    }

    public void require(String permission) {if(!allowed(permission))throw new BusinessException(403,"当前角色没有此操作权限");}
}
