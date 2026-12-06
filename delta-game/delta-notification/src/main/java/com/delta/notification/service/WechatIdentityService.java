package com.delta.notification.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.exception.BusinessException;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.user.controller.InviteController;
import com.delta.user.entity.User;
import com.delta.user.mapper.UserMapper;
import com.delta.user.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Objects;

import static com.delta.notification.service.WechatWebLoginService.hasPhone;
import static com.delta.notification.service.WechatWebLoginService.version;

/**
 * 网页微信登录身份服务（读写独立的 wechat_login_identity 表，彻底与公众号通知绑定解耦）。
 * 按 (app_id, openid) 精确识别；未核验共同签发方时，跨应用首次关联必须验证手机号，并在登录/绑定时按规则同步昵称和头像。
 */
@Service
@RequiredArgsConstructor
public class WechatIdentityService {
    private final JdbcTemplate jdbc;
    private final UserService users;
    private final UserMapper mapper;
    private final CrossModuleMapper identities;
    private final InviteController invites;
    private final WechatLoginIdentityStore loginStore;
    private final com.delta.common.security.service.TokenService tokens;
    private final com.delta.user.service.WebLoginPolicy loginPolicy;
    private final org.springframework.transaction.PlatformTransactionManager transactionManager;
    @Autowired(required = false)
    private WechatProfileSyncService profileSync;

    @Transactional(rollbackFor = Exception.class)
    public WechatWebLoginService.Completion signIfBound(String appId, String openid, String unionid,
                                                        String nickname, String headimgurl) {
        Long id = loginStore.findOwner(appId, openid, false);
        if (id == null) return null;
        User existing = users.getById(id);
        if (existing == null) {
            loginStore.deleteIfUserDeleted(appId, openid, id);
            return null;
        }
        User account = lockAccount(id);
        Long lockedOwner = loginStore.findOwner(appId, openid, true);
        if (!Objects.equals(lockedOwner, id)) throw changed();
        if (originalPhoneRequired(appId, openid)) return null;
        loginStore.updateUnionidIfBlank(appId, openid, unionid);
        if (!hasPhone(account)) return null;
        syncProfile(account, nickname, headimgurl);
        return sign(users.getById(id));
    }

    public boolean originalPhoneRequired(String appId, String openid) {
        return loginStore.legacyPhoneGuard(appId, openid) != null;
    }

    public void checkOriginalPhone(Map<String,String> claim, String phone) {
        Long id = source(claim);
        if (id == null) throw changed();
        User user = requireAccount(id);
        String app = claim.get("appId"), openid = claim.get("openid");
        String expected = loginStore.legacyPhoneGuard(app, openid);
        if (expected == null || !Objects.equals(id, loginStore.findOwner(app, openid, false))
                || !Objects.equals(version(user), claim.get("sourceVersion"))
                || !Objects.equals(user.getPhone(), phone)
                || !expected.equals(WechatLoginIdentityStore.phoneGuard(id, openid, phone)))
            throw new BusinessException(409, "请验证原账号已绑定的手机号；号码已变更或不可用时请联系客服");
    }

    @Transactional(rollbackFor = Exception.class)
    public WechatWebLoginService.Completion acceptOriginalPhone(Map<String,String> claim, String phone) {
        Long id = source(claim);
        if (id == null) throw changed();
        User user = lockAccount(id);
        String app = claim.get("appId"), openid = claim.get("openid");
        if (!Objects.equals(loginStore.findOwner(app, openid, true), id)) throw changed();
        checkOriginalPhone(claim, phone);
        if (!loginStore.acceptPhoneGuard(app, id, openid, WechatLoginIdentityStore.phoneGuard(id, openid, phone))) throw changed();
        loginStore.updateUnionidIfBlank(app, openid, claim.get("unionid"));
        touch(id);
        syncProfile(user, claim.get("nickname"), claim.get("headimgurl"));
        return sign(users.getById(id));
    }

    private void rejectUnverifiedLegacy(String app, String openid) {
        if (originalPhoneRequired(app, openid)) throw new BusinessException(409, "请先通过微信登录验证原账号手机号");
    }

    private void requireSelfService(Long id) {
        if (mapper.manualWechatRecoveryRequired(id) > 0) throw new BusinessException(409, "该历史账号须先由客服核实原账号归属");
    }

    private WechatWebLoginService.Completion sign(User user) {
        requireSelfService(user.getId());
        return new WechatWebLoginService.Completion(
                tokens.createToken(user.getId(), com.delta.common.enums.UserTypeEnum.USER), user.getId(),
                user.getNickname(), user.getAvatar(), true, null, null);
    }

    public User requireAccount(Long id) {
        return requireUsable(users.getById(id));
    }

    @Transactional(rollbackFor = Exception.class)
    public User findWechatAccount(String appId, String openid, String unionid) {
        Long id = loginStore.findOwner(appId, openid, false);
        if (id == null) return null;
        User existing = users.getById(id);
        if (existing == null) {
            loginStore.deleteIfUserDeleted(appId, openid, id);
            return null;
        }
        return requireUsable(existing);
    }

    /** 仅校验登录身份表 wechat_login_identity，绝不与打手/管理员/客服公众号通知绑定发生 409 冲突。 */
    @Transactional(rollbackFor = Exception.class)
    public void checkAvailableOpenidForUser(String appId, String openid, Long allowedUserId) {
        if (appId == null || appId.isBlank() || openid == null || openid.isBlank()) return;
        Long uid = loginStore.findOwner(appId, openid, false);
        if (uid == null || Objects.equals(uid, allowedUserId)) return;
        if (users.getById(uid) == null) {
            loginStore.deleteIfUserDeleted(appId, openid, uid);
            return;
        }
        throw new BusinessException(409, "该微信已绑定其他用户账号，请先解绑后再试");
    }

    public User findPhoneAccount(String phone) {
        User user = users.getByPhone(phone);
        return user == null ? null : requireUsable(user);
    }

    public boolean hasWechat(Long id) {
        return loginStore.hasAny(id);
    }

    String accountWechat(String appId, Long id, boolean lock) {
        return loginStore.findOpenid(appId, id, lock);
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public WechatWebLoginService.Completion bindNewPhone(Map<String, String> proof, String phone) {
        String appId = proof.get("appId");
        String openid = proof.get("openid");
        String unionid = proof.getOrDefault("unionid", "");
        Long source = source(proof);
        User user = source == null ? null : lockAccount(source);
        rejectUnverifiedLegacy(appId, openid);
        verifySource(proof, user);
        try {
            if (findPhoneAccount(phone) != null) throw changed();
            if (user == null) {
                user = users.registerNewPhone(phone);
                setNewBinding(appId, user.getId(), openid, unionid, false);
                bindInvite(user.getId(), proof.get("invite"));
            } else {
                mapper.releaseDeletedPhone(phone);
                String legacyOpenid = user.getOpenid();
                identities.syncVerifiedIdentity(legacyOpenid, legacyOpenid, phone);
                rows("UPDATE `user` SET phone=?,auth_version=COALESCE(auth_version,0)+1 WHERE id=? AND deleted=0", phone, user.getId());
                user.setPhone(phone);
                loginStore.updateUnionidIfBlank(appId, openid, unionid);
            }
            if (profileSync != null) profileSync.applyIfEligible(user.getId(), proof.get("nickname"), proof.get("headimgurl"), source == null);
            return sign(users.getById(user.getId()));
        } catch (DuplicateKeyException failure) {
            throw changed();
        }
    }

    public void checkTransferSource(Map<String, String> proof) {
        Long sourceId = source(proof);
        if (sourceId == null) return;
        User source = requireAccount(sourceId);
        if (hasPhone(source) || !Objects.equals(proof.get("sourceVersion"), version(source))
                || !Objects.equals(sourceId, loginStore.findOwner(proof.get("appId"), proof.get("openid"), false))) throw changed();
        assertIdentityOnly(source);
    }

    // 按固定顺序锁定相关账号并复核绑定快照；只转移微信登录身份，不合并订单或资金，也不影响公众号通知。
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public WechatWebLoginService.Completion merge(Map<String, String> proof) {
        String appId = proof.get("appId");
        String openid = proof.get("openid");
        String unionid = proof.getOrDefault("unionid", "");
        Long targetId = Long.valueOf(proof.get("target"));
        Long sourceId = source(proof);
        if (targetId.equals(sourceId)) throw changed();
        User source = null;
        User target;
        if (sourceId != null && sourceId < targetId) {
            source = lockAccount(sourceId);
            target = lockAccount(targetId);
        } else {
            target = lockAccount(targetId);
            if (sourceId != null) source = lockAccount(sourceId);
        }
        requireSelfService(targetId);
        if (!Objects.equals(proof.get("phone"), target.getPhone()) || !Objects.equals(proof.get("targetVersion"), version(target)))
            throw changed();
        rejectUnverifiedLegacy(appId, openid);
        verifySource(proof, source);
        if (!Objects.equals(proof.get("targetWechat"), accountWechat(appId, targetId, true))) throw changed();
        if (source == null) {
            setNewBinding(appId, targetId, openid, unionid, true);
        } else {
            assertIdentityOnly(source);
            if (loginStore.transfer(appId, sourceId, targetId, openid, unionid) != 1) throw changed();
            touch(sourceId);
        }
        touch(targetId);
        syncProfile(target, proof.get("nickname"), proof.get("headimgurl"));
        return sign(users.getById(targetId));
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public User attachToExisting(Long id, String expectedVersion, String appId, String openid, String unionid,
                                 String nickname, String headimgurl) {
        User user = lockAccount(id);
        requireSelfService(id);
        if (!Objects.equals(expectedVersion, version(user))) throw changed();
        Long owner = loginStore.findOwner(appId, openid, true);
        rejectUnverifiedLegacy(appId, openid);
        if (Objects.equals(id, owner)) {
            loginStore.updateUnionidIfBlank(appId, openid, unionid);
            syncProfile(user, nickname, headimgurl);
            return hasPhone(user) ? null : user;
        }
        if (!hasPhone(user) || !accountWechat(appId, id, true).isEmpty()) throw changed();
        if (owner != null) {
            User source = users.getById(owner);
            if (source == null) {
                loginStore.deleteIfUserDeleted(appId, openid, owner);
            } else {
                requireUsable(source);
                if (hasPhone(source)) throw new BusinessException(409, "该微信已绑定其他正式账号，请联系客服");
                return source;
            }
        }
        checkAvailableOpenidForUser(appId, openid, id);
        setNewBinding(appId, id, openid, unionid, false);
        syncProfile(user, nickname, headimgurl);
        return null;
    }

    /** 解绑网页微信登录仅删除 wechat_login_identity，绝不删除用户的公众号通知订阅。 */
    @Transactional(rollbackFor = Exception.class)
    public void detach(Long id) {
        User user = lockAccount(id);
        requireSelfService(id);
        if (!hasPhone(user)) throw new BusinessException(409, "请先绑定手机号，再解绑微信");
        if (!loginPolicy.phoneEnabled()) throw new BusinessException(409, "当前站点未开放手机号登录，暂不能解绑微信");
        loginStore.deleteAllForUser(id);
        touch(id);
    }

    private void syncProfile(User user, String nickname, String headimgurl) {
        if (profileSync == null || user == null) return;
        profileSync.applyIfEligible(user.getId(), nickname, headimgurl);
    }

    private void assertIdentityOnly(User source) {
        long id = source.getId();
        long chat = com.delta.common.chat.util.ChatParticipantId.encodeUser(id);
        if (source.getOpenid() == null || !source.getOpenid().startsWith("oa-") || source.isPasswordSet()
                || has("SELECT COUNT(*) FROM `order` WHERE user_id=?", id)
                || has("SELECT COUNT(*) FROM payment WHERE user_id=?", id)
                || has("SELECT COUNT(*) FROM wallet WHERE user_id=? AND (balance<>0 OR frozen_amount<>0)", id)
                || has("SELECT COUNT(*) FROM `transaction` WHERE user_type='USER' AND user_id=?", id)
                || has("SELECT COUNT(*) FROM privacy_request WHERE user_id=?", id)
                || has("SELECT COUNT(*) FROM identity_verification WHERE user_id=?", id)
                || has("SELECT COUNT(*) FROM player WHERE openid=?", source.getOpenid())
                || has("SELECT COUNT(*) FROM invite_relation WHERE inviter_id=? OR invitee_id=?", id, id)
                || has("SELECT COUNT(*) FROM invite_code WHERE user_id=?", id)
                || has("SELECT COUNT(*) FROM user_coupon WHERE user_id=?", id)
                || has("SELECT COUNT(*) FROM user_game_info WHERE user_id=?", id)
                || has("SELECT COUNT(*) FROM user_favorite WHERE user_id=?", id)
                || has("SELECT COUNT(*) FROM player_follow WHERE user_id=?", id)
                || has("SELECT COUNT(*) FROM chat_session WHERE id1=? OR id2=?", chat, chat)
                || has("SELECT COUNT(*) FROM guest_user_link WHERE registered_user_id=?", id))
            throw new BusinessException(422, "原微信账号可能有业务记录或资产，不能转移。请使用未注册的手机号绑定原账号，或联系平台客服");
    }

    private void setNewBinding(String appId, Long id, String openid, String unionid, boolean replace) {
        Long owner = loginStore.findOwner(appId, openid, true);
        if (owner != null) throw changed();
        try {
            loginStore.save(appId, id, openid, unionid, replace);
        } catch (DuplicateKeyException error) {
            throw changed();
        }
    }

    private void bindInvite(Long userId, String code) {
        if (code == null || code.isBlank()) return;
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override public void afterCommit() {
                        var write = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
                        write.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                        try { write.executeWithoutResult(status -> invites.bindCode(userId, code)); }
                        catch (RuntimeException ignored) { /* optional attribution */ }
                    }
                });
    }

    private void verifySource(Map<String, String> proof, User user) {
        Long owner = loginStore.findOwner(proof.get("appId"), proof.get("openid"), true);
        if (user == null ? owner != null : !Objects.equals(owner, user.getId())
                || hasPhone(user) || !Objects.equals(proof.get("sourceVersion"), version(user))) throw changed();
    }

    private User lockAccount(Long id) {
        return requireUsable(users.getOne(new LambdaQueryWrapper<User>().eq(User::getId, id).last("FOR UPDATE")));
    }

    private User requireUsable(User user) {
        if (user == null || !Integer.valueOf(1).equals(user.getStatus()) || Integer.valueOf(1).equals(user.getIsGuest()))
            throw new BusinessException(403, "账号暂不可用，请联系客服");
        return user;
    }

    private static Long source(Map<String, String> proof) {
        String raw = proof.getOrDefault("source", "");
        return raw.isEmpty() ? null : Long.valueOf(raw);
    }

    private void touch(Long id) { rows("UPDATE `user` SET auth_version=COALESCE(auth_version,0)+1 WHERE id=?", id); }

    private boolean has(String sql, Object... args) {
        Integer count = jdbc.queryForObject(sql, Integer.class, args);
        return count != null && count > 0;
    }

    private int rows(String sql, Object... args) { return jdbc.update(sql, args); }

    static BusinessException changed() { return new BusinessException(409, "绑定状态已变化，请重新授权并验证手机号"); }
}
