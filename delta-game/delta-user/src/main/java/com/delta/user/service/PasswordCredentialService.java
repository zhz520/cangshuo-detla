package com.delta.user.service;

import org.springframework.transaction.annotation.Propagation;
import com.delta.common.domain.R;
import com.delta.common.enums.UserTypeEnum;
import com.delta.common.security.service.TokenService;
import com.delta.user.dto.LoginResponse;
import com.delta.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 封装密码登录及短信找回流程；写入与登录核验由调用方事务协调。 */
@Service
@RequiredArgsConstructor
public class PasswordCredentialService {
    private final UserService userService;
    private final TokenService tokenService;
    private final com.delta.common.security.service.VerificationService verification;
    private final com.delta.common.security.service.RateLimitService limits;
    private final com.delta.user.service.UserPasswordService passwords;
    private final String dummyPasswordHash=new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode("unused-account-password-1234");

    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    R<Void> resetPassword(com.delta.user.dto.PasswordResetRequest body) {
        verification.verify(body.phone(),"RESET","RESET",body.requestId(),body.code());
        passwords.reset(body.phone(),body.password(),body.confirmation());
        return R.ok();
    }

    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    R<LoginResponse> passwordLogin(com.delta.user.dto.PasswordLoginRequest request, String remoteAddress,
                                           org.springframework.security.crypto.password.PasswordEncoder passwordEncoder) {
        limits.check("user-password-ip:"+remoteAddress,50,600);
        limits.check("user-password-phone:"+request.getPhone(),10,600);
        verification.verifyLoginCaptcha(request.getCaptchaId(),request.getCaptchaCode(),remoteAddress);
        User user=userService.getOne(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<User>().eq(User::getPhone,request.getPhone()).last("FOR UPDATE"));
        boolean matched=passwordEncoder.matches(request.getPassword(),user!=null&&user.isPasswordSet()?user.getPassword():dummyPasswordHash);
        if(user==null || !user.isPasswordSet() || !Integer.valueOf(1).equals(user.getStatus()) || !matched) return R.fail(400,"手机号或密码错误，或账号不可用");
        return R.ok(loginResponse(tokenService, user));
    }

    public static LoginResponse loginResponse(TokenService tokenService, User user) {
        String token = tokenService.createToken(user.getId(), UserTypeEnum.USER);
        LoginResponse resp = new LoginResponse();
        resp.setToken(token);
        resp.setUserId(user.getId());
        resp.setNickname(user.getNickname());
        resp.setAvatar(user.getAvatar());
        resp.setPasswordSetupRequired(false);
        resp.setPhoneBound(user.getPhone()!=null&&!user.getPhone().isBlank());
        return resp;
    }
}
