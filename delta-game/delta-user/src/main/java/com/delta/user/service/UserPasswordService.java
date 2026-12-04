package com.delta.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.exception.BusinessException;
import com.delta.common.security.utils.PasswordPolicy;
import com.delta.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 负责短信核验后的密码重置，以及已登录用户在账户内设置或变更密码。 */
@Service
@RequiredArgsConstructor
public class UserPasswordService {
    private final UserService users;
    private final PasswordEncoder encoder;

    /** 由已经核验短信的找回流程调用；锁定手机号对应账户后更新密码和身份版本。 */
    @Transactional(rollbackFor=Exception.class)
    public void reset(String phone,String password,String confirmation) {
        PasswordPolicy.validateUser(password);
        if(!password.equals(confirmation))throw new BusinessException(400,"两次输入的密码不一致");
        User user=users.getOne(new LambdaQueryWrapper<User>().eq(User::getPhone,phone).last("FOR UPDATE"));
        if(user==null||!Integer.valueOf(1).equals(user.getStatus()))throw new BusinessException(400,"账号暂不可重置，请联系平台客服");
        User update=new User();update.setId(user.getId());update.setPassword(encoder.encode(password));
        update.setAuthVersion((user.getAuthVersion()==null?0:user.getAuthVersion())+1);
        if(!users.updateById(update))throw new IllegalStateException("密码重置失败");
    }
    /** 锁定当前登录用户的记录；已有密码时还须匹配当前密码，游客不得变更。 */
    @Transactional(rollbackFor = Exception.class)
    public User change(Long userId, String currentPassword, String password, String confirmation) {
        PasswordPolicy.validateUser(password);
        if (!password.equals(confirmation)) throw new BusinessException(400, "两次输入的密码不一致");
        User user = users.getOne(new LambdaQueryWrapper<User>().eq(User::getId, userId).last("FOR UPDATE"));
        if (user == null || !Integer.valueOf(1).equals(user.getStatus()) || Integer.valueOf(1).equals(user.getIsGuest()))
            throw new BusinessException(403, "账号暂不可用");
        if (user.getPhone() == null || !user.getPhone().matches("1[0-9]{10}"))
            throw new BusinessException(409, "请先绑定手机号");
        if (user.isPasswordSet() && (currentPassword == null || !encoder.matches(currentPassword, user.getPassword())))
            throw new BusinessException(400, "当前密码不正确，可用短信验证码找回");
        User update = new User();
        update.setId(user.getId());
        update.setPassword(encoder.encode(password));
        update.setAuthVersion((user.getAuthVersion() == null ? 0L : user.getAuthVersion()) + 1);
        if (!users.updateById(update)) throw new IllegalStateException("密码保存失败");
        return user;
    }
}
