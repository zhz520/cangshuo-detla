package com.delta.system.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.annotation.OpLog;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.common.exception.BusinessException;
import com.delta.common.security.utils.AdminRolePolicy;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.system.entity.Admin;
import com.delta.system.service.AdminService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/system/admin")
@RequiredArgsConstructor
public class AdminController {
    private final AdminService adminService;
    private final PasswordEncoder passwordEncoder;

    /** 强制下线通过撤销工作人员会话实现，不删除账号或更改启用状态。 */
    @PostMapping("/{id}/force-offline")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN') and @staffPermissions.allowed('system.manage')")
    @OpLog(module = "staff", operation = "强制工作人员下线")
    public R<Void> forceOffline(@PathVariable long id) {
        adminService.forceOffline(id);
        return R.ok();
    }

    @GetMapping("/list")
    public R<Page<Admin>> list(PageQuery query, @RequestParam(value = "username", required = false) String username) {
        LambdaQueryWrapper<Admin> wrapper = new LambdaQueryWrapper<Admin>()
                .like(username != null, Admin::getUsername, username)
                .orderByDesc(Admin::getCreatedAt);
        return R.ok(adminService.page(new Page<>(query.getPageNum(), query.getPageSize()), wrapper));
    }

    @GetMapping("/{id}")
    public R<Admin> getById(@PathVariable Long id) {
        Admin admin = adminService.getById(id);
        if (admin != null) admin.setPassword(null);
        return R.ok(admin);
    }

    @OpLog(module = "system", operation = "新增管理员")
    @PostMapping
    public R<Void> add(@RequestBody Admin admin) {
        adminService.save(admin);
        return R.ok();
    }

    @OpLog(module = "system", operation = "编辑管理员")
    @PutMapping
    public R<Void> update(@RequestBody Admin admin) {
        if (admin.getId() == null) throw new BusinessException(400, "管理员ID不能为空");
        Admin update = new Admin();
        update.setId(admin.getId());
        if (admin.getUsername() != null) {
            String username = admin.getUsername().trim();
            if (!username.matches("[A-Za-z0-9_.@-]{3,64}")) throw new BusinessException(400, "账号须为3～64位字母、数字或 _ . @ -");
            update.setUsername(username);
        }
        update.setNickname(admin.getNickname());
        update.setAvatar(admin.getAvatar());
        update.setPhone(admin.getPhone() == null ? null : admin.getPhone().trim());
        if (StringUtils.hasText(admin.getRole())) update.setRole(AdminRolePolicy.normalize(admin.getRole()));
        if (admin.getStatus() != null) {
            if (admin.getStatus() != 0 && admin.getStatus() != 1) throw new BusinessException(400, "账号状态无效");
            update.setStatus(admin.getStatus());
        }
        if (StringUtils.hasText(admin.getPassword())) {
            com.delta.common.security.utils.PasswordPolicy.validate(admin.getPassword());
            update.setPassword(passwordEncoder.encode(admin.getPassword()));
        }
        if (!adminService.updateAdmin(update)) throw new BusinessException(404, "管理员不存在");
        return R.ok();
    }

    /** 禁止删除当前登录账号；删除管理员前检查是否仍有可用的管理账号。 */
    @OpLog(module = "system", operation = "删除管理员")
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        if (id.equals(SecurityUtils.getUserId())) return R.fail(409, "不能删除当前登录账号");
        Admin target = adminService.getById(id);
        if (target == null) return R.fail(404, "管理员不存在");
        try {
            if ("ADMIN".equals(AdminRolePolicy.normalize(target.getRole()))) {
                long activeAdmins = adminService.count(new LambdaQueryWrapper<Admin>()
                        .eq(Admin::getRole, "ADMIN").eq(Admin::getStatus, 1));
                if (activeAdmins <= 1) return R.fail(409, "至少保留一个启用中的管理员");
            }
        } catch (BusinessException invalidRole) {
            return R.fail(409, "管理员角色数据异常，请先修正角色");
        }
        adminService.removeById(id);
        return R.ok();
    }
}
