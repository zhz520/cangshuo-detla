package com.delta.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.user.entity.User;
import com.delta.user.mapper.UserMapper;
import com.delta.user.service.UserService;
import com.delta.user.service.WalletService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;

import java.util.concurrent.ThreadLocalRandom;

@Service
@RequiredArgsConstructor
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements UserService {
    private final WalletService walletService;
    private final CrossModuleMapper crossModuleMapper;

    private static final String[] PREFIXES = {
            "玩家", "勇者", "冒险家", "旅行者", "星辰", "闪电", "暗影", "烈焰", "极光", "流星"
    };

    /** 生成随机昵称，如"勇者8321" */
    private String generateRandomNickname() {
        String prefix = PREFIXES[ThreadLocalRandom.current().nextInt(PREFIXES.length)];
        int suffix = ThreadLocalRandom.current().nextInt(1000, 10000);
        return prefix + suffix;
    }

    @Override
    public User getByOpenid(String openid) {
        return getOne(new LambdaQueryWrapper<User>().eq(User::getOpenid, openid).eq(User::getIsGuest, 0));
    }

    @Override
    public User getByPhone(String phone) {
        var matches=list(new LambdaQueryWrapper<User>()
                .eq(User::getPhone, phone)
                .eq(User::getIsGuest, 0)
                .last("LIMIT 2"));
        if(matches.size()>1) throw new com.delta.common.exception.BusinessException(409,"手机号状态异常，请联系客服");
        return matches.isEmpty()?null:matches.get(0);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public User loginOrRegister(String openid, String nickname, String avatar) {
        User user = getByOpenid(openid);
        if (user == null) {
            // A deleted WeChat account must not keep the unique openid reserved forever.
            baseMapper.releaseDeletedOpenid(openid);
            user = new User();
            user.setOpenid(openid);
            user.setNickname((nickname != null && !nickname.isEmpty()) ? nickname : generateRandomNickname());
            user.setAvatar(avatar);
            user.setStatus(1);
            user.setIsGuest(0);
            try {
                save(user);
                walletService.initWallet(user.getId());
            } catch (DuplicateKeyException race) {
                user = getByOpenid(openid);
                if (user == null) throw race;
            }
        }
        return user;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public User loginOrRegisterByPhone(String phone) {
        User user = getByPhone(phone);
        if (user == null) {
            try {
                user = registerNewPhone(phone);
            } catch (DuplicateKeyException race) {
                user = getByPhone(phone);
                if (user == null) throw new com.delta.common.exception.BusinessException(403,"账号暂不可用，请联系客服");
            }
        } else if (user.getPhone() == null || user.getPhone().isEmpty()) {
            user.setPhone(phone);
            updateById(user);
        }
        return user;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public User registerNewPhone(String phone) {
        baseMapper.releaseDeletedPhone(phone);
        if (baseMapper.countReservedPhone(phone, null) > 0)
            throw new DuplicateKeyException("Phone identity already exists");
        User user = new User();
        user.setOpenid("h5:" + phone);
        user.setNickname(generateRandomNickname());
        user.setAvatar("");
        user.setPhone(phone);
        user.setStatus(1);
        user.setIsGuest(0);
        save(user);
        walletService.initWallet(user.getId());
        return user;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public WechatPhoneLogin loginWithVerifiedWechatPhone(String openid, String phone) {
        com.delta.common.security.service.VerificationService.requirePhone(phone);
        if (openid == null || openid.isBlank()) throw new com.delta.common.exception.BusinessException(400, "微信身份无效");
        var accounts = list(new LambdaQueryWrapper<User>().eq(User::getPhone, phone)
                .eq(User::getIsGuest, 0).last("LIMIT 2 FOR UPDATE"));
        if (accounts.size() > 1) throw new com.delta.common.exception.BusinessException(409, "手机号状态异常，请联系客服");
        if (!accounts.isEmpty()) {
            User account = accounts.get(0);
            if (!Integer.valueOf(1).equals(account.getStatus()))
                throw new com.delta.common.exception.BusinessException(403, "账号已被封禁");
            String currentOpenid = account.getOpenid();
            if (openid.equals(currentOpenid)) return new WechatPhoneLogin(account, false);
            if (currentOpenid != null && !currentOpenid.isBlank() && !currentOpenid.startsWith("h5:"))
                throw new com.delta.common.exception.BusinessException(409, "该手机号已绑定其他微信账号");
            baseMapper.releaseDeletedOpenid(openid);
            User update = new User();
            update.setId(account.getId());
            update.setOpenid(openid);
            update.setAuthVersion((account.getAuthVersion() == null ? 0 : account.getAuthVersion()) + 1);
            if (!updateById(update)) throw new IllegalStateException("Failed to update WeChat identity");
            crossModuleMapper.syncVerifiedIdentity(currentOpenid, openid, phone);
            account.setOpenid(openid);
            account.setAuthVersion(update.getAuthVersion());
            return new WechatPhoneLogin(account, false);
        }
        baseMapper.releaseDeletedOpenid(openid);
        baseMapper.releaseDeletedPhone(phone);
        if (baseMapper.countReservedPhone(phone, null) > 0)
            throw new DuplicateKeyException("Phone identity already exists");
        User user = new User();
        user.setOpenid(openid);
        user.setNickname(generateRandomNickname());
        user.setAvatar("");
        user.setPhone(phone);
        user.setStatus(1);
        user.setIsGuest(0);
        if (!save(user)) throw new IllegalStateException("Failed to create WeChat account");
        walletService.initWallet(user.getId());
        return new WechatPhoneLogin(user, true);
    }

    @Override
    public void syncUserProfileToPlayerIfSameOpenid(Long userId) {
        User user = getById(userId);
        if (user == null || user.getOpenid() == null || user.getOpenid().isEmpty()) return;
        String nickname = user.getNickname() != null ? user.getNickname() : "";
        String avatar = user.getAvatar() != null ? user.getAvatar() : "";
        crossModuleMapper.updatePlayerProfileByOpenid(user.getOpenid(), nickname, avatar);
    }
}
