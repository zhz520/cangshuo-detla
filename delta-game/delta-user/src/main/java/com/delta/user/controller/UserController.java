package com.delta.user.controller;

import org.springframework.context.annotation.Import;
import com.delta.user.service.VerifiedPhoneBinding;
import com.delta.common.domain.R;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.user.dto.UserProfileVO;
import com.delta.user.entity.User;
import com.delta.user.entity.Wallet;
import com.delta.user.service.UserService;
import com.delta.user.service.WalletService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@Import(VerifiedPhoneBinding.class)
@RequestMapping("/user")
@RequiredArgsConstructor
public class UserController {
    private final VerifiedPhoneBinding commands;

    private final UserService userService;
    private final WalletService walletService;
    private final com.delta.common.security.service.VerificationService verification;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.delta.common.moderation.TextModerationService moderation;

    @GetMapping("/profile")
    public R<UserProfileVO> profile() {
        Long userId = SecurityUtils.getUserId();
        User user = userService.getById(userId);
        Wallet wallet = walletService.getByUserId(userId);
        UserProfileVO vo = new UserProfileVO();
        vo.setId(user.getId());
        vo.setNickname(user.getNickname());
        vo.setAvatar(user.getAvatar());
        vo.setPhone(user.getPhone());
        vo.setBalance(wallet != null ? wallet.getBalance() : java.math.BigDecimal.ZERO);
        return R.ok(vo);
    }

    @PutMapping("/profile")
    public R<Void> updateProfile(@RequestBody User user) {
        if(user.getNickname()!=null && (user.getNickname().isBlank() || user.getNickname().length()>64)) return R.fail(400,"昵称长度不符合要求");
        if(user.getNickname()!=null && moderation!=null && moderation.containsSensitiveWord(user.getNickname())) return R.fail(400,"昵称包含违规内容，请修改后重试");
        if(user.getAvatar()!=null && !(user.getAvatar().isEmpty() || user.getAvatar().matches("/file/.{1,500}"))) return R.fail(400,"头像地址无效");
        User update=new User();update.setId(SecurityUtils.getUserId());update.setNickname(user.getNickname());update.setAvatar(user.getAvatar());
        userService.updateById(update);
        // Player public profile is independently reviewed; do not copy user avatar/nickname into it.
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
