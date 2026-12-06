package com.delta.user.controller;

import org.springframework.context.annotation.Import;
import com.delta.user.service.VerifiedPhoneBinding;
import com.delta.common.domain.R;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.user.dto.UserProfileVO;
import com.delta.user.dto.UserProfileUpdateRequest;
import com.delta.user.service.UserProfileReviewService;
import com.delta.user.service.UserProfileService;
import com.delta.user.entity.User;
import com.delta.user.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@Import({VerifiedPhoneBinding.class, UserProfileService.class, UserProfileReviewService.class})
@RequestMapping("/user")
@RequiredArgsConstructor
public class UserController {
    private final VerifiedPhoneBinding commands;

    private final UserService userService;
    private final UserProfileService profiles;
    private final UserProfileReviewService profileReviews;
    private final com.delta.common.security.service.VerificationService verification;
    @GetMapping("/profile")
    public R<UserProfileVO> profile() {
        return R.ok(profiles.find(SecurityUtils.getUserId()));
    }

    @PutMapping("/profile")
    public R<Void> updateProfile(@RequestBody UserProfileUpdateRequest request) {
        profiles.update(SecurityUtils.getUserId(), request);
        return R.ok();
    }

    @DeleteMapping("/profile/review")
    public R<Void> cancelProfileReview() {
        profileReviews.cancelPending(SecurityUtils.getUserId());
        return R.ok();
    }

    @PostMapping("/phone/code")
    public R<java.util.Map<String,Object>> phoneCode(@RequestBody java.util.Map<String,String> body,jakarta.servlet.http.HttpServletRequest request) {
        User user=userService.getById(SecurityUtils.getUserId());String purpose=body.get("purpose");
        if(!java.util.Set.of("BIND_OLD","BIND_NEW").contains(purpose==null?"":purpose)) return R.fail(400,"验证码用途无效");
        String phone="BIND_OLD".equals(purpose)?user.getPhone():body.get("phone");
        return R.ok(verification.send(phone,purpose,String.valueOf(user.getId()),body.get("captchaId"),body.get("captchaCode"),request.getRemoteAddr()));
    }

    @PutMapping("/phone")
    public R<Void> bindPhone(@RequestBody java.util.Map<String, String> body) {
        return commands.bindPhone(body);
    }
}
