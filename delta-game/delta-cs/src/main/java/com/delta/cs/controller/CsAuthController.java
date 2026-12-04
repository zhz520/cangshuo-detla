package com.delta.cs.controller;

import com.delta.common.domain.R;
import com.delta.cs.dto.AdminLoginRequest;
import com.delta.cs.dto.AdminLoginResponse;
import com.delta.cs.service.AdminAuthService;
import com.delta.common.security.service.VerificationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/cs/auth")
@RequiredArgsConstructor
public class CsAuthController {
    private final AdminAuthService adminAuthService;
    private final VerificationService verification;

    private final com.delta.common.security.service.TokenService tokens;

    private final com.delta.common.security.service.StaffSessionRotation rotation;

    // 刷新只接受已登录的管理员或客服，交由员工会话轮换服务处理；响应不缓存。
    @PostMapping("/refresh")
    @org.springframework.security.access.prepost.PreAuthorize("hasAnyRole('ADMIN','CS')")
    public R<Map<String,String>> refresh(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return R.ok(Map.of("token", tokens.refreshStaff(tokens.getToken(request), rotation)));
    }

    @GetMapping("/captcha")
    public R<Map<String,String>> captcha(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store, private");
        return R.ok(verification.captcha(request.getRemoteAddr()));
    }

    @PostMapping("/login")
    public R<AdminLoginResponse> login(@RequestBody AdminLoginRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return R.ok(adminAuthService.login(request));
    }
}
