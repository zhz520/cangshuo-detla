package com.delta.user.service;

import com.delta.common.domain.R;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class VerifiedPhoneBinding {
    private final UserService userService;
    private final com.delta.user.mapper.UserMapper userMapper;
    private final com.delta.common.security.service.VerificationService verification;
    private final com.delta.common.mapper.CrossModuleMapper crossModuleMapper;

    @Transactional(rollbackFor = Exception.class)
    public R<Void> bindPhone(java.util.Map<String, String> body) {
        String phone = body != null ? body.getOrDefault("phone", "") : "";
        com.delta.common.security.service.VerificationService.requirePhone(phone);
        User current=userService.getOne(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<User>().eq(User::getId,SecurityUtils.getUserId()).last("FOR UPDATE"));
        if(current==null) return R.fail(404,"账号不存在");
        if(!Integer.valueOf(1).equals(current.getStatus())) return R.fail(403,"账号已被封禁");
        if (userMapper.manualWechatRecoveryRequired(current.getId()) > 0)
            return R.fail(409,"该历史账号须先由客服核实原账号归属");
        if(current.getPhone()!=null && !current.getPhone().isBlank())
            verification.verify(current.getPhone(),"BIND_OLD",String.valueOf(current.getId()),body.get("oldRequestId"),body.get("oldCode"));
        verification.verify(phone,"BIND_NEW",String.valueOf(current.getId()),body.get("requestId"),body.get("code"));
        User existing=userService.getByPhone(phone);
        if(existing!=null && !existing.getId().equals(current.getId())) return R.fail(409,"该手机号暂不可绑定，请联系客服");
        userMapper.releaseDeletedPhone(phone);
        User user = new User();
        user.setId(SecurityUtils.getUserId());
        user.setPhone(phone);
        user.setAuthVersion((current.getAuthVersion()==null?0:current.getAuthVersion())+1);
        String newOpenid=current.getOpenid()!=null && current.getOpenid().startsWith("h5:")?"h5:"+phone:current.getOpenid();
        user.setOpenid(newOpenid);
        crossModuleMapper.syncVerifiedIdentity(current.getOpenid(),newOpenid,phone);
        userService.updateById(user);
        return R.ok();
    }
}
