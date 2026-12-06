package com.delta.admin;

import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.delta.notification.service.WechatIdentityService;
import com.delta.notification.service.WechatLoginIdentityStore;
import com.delta.common.exception.BusinessException;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.common.security.service.TokenService;
import com.delta.user.controller.InviteController;
import com.delta.user.entity.User;
import com.delta.user.mapper.UserMapper;
import com.delta.user.service.UserService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WechatIdentityServiceTest {
    static final String APP = "wx-login-app";
    final UserService users = mock(UserService.class);
    final TokenService tokens = mock(TokenService.class);
    final com.delta.user.service.WebLoginPolicy loginPolicy = mock(com.delta.user.service.WebLoginPolicy.class);
    JdbcTemplate jdbc;
    TransactionTemplate transaction;
    final UserMapper userMapper = mock(UserMapper.class);
    WechatLoginIdentityStore loginStore;
    WechatIdentityService service;
    final Map<String,String> confirm = Map.of("appId", APP, "source","1","sourceVersion","0","target","2",
            "targetVersion","0","phone","13800000002","openid","wechat-source-01","targetWechat","wechat-previous-01");

    @BeforeEach void setup() {
        TableInfoHelper.initTableInfo(new org.apache.ibatis.builder.MapperBuilderAssistant(
                new com.baomidou.mybatisplus.core.MybatisConfiguration(), "wechat-identity-test"), User.class);
        var db = new JdbcDataSource();
        db.setURL("jdbc:h2:mem:wechat-bind-" + UUID.randomUUID() + ";MODE=MySQL;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(db);
        jdbc.execute("CREATE TABLE sys_config(config_key VARCHAR(128) PRIMARY KEY,config_value VARCHAR(128))");
        jdbc.update("INSERT INTO sys_config VALUES('wechat.official.app_id',?)", APP);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(db));
        jdbc.execute("CREATE TABLE `user`(id BIGINT PRIMARY KEY,openid VARCHAR(64),phone VARCHAR(20),auth_version BIGINT,deleted INT)");
        jdbc.execute("CREATE TABLE `order`(id BIGINT PRIMARY KEY,user_id BIGINT)");
        jdbc.execute("CREATE TABLE payment(user_id BIGINT)");
        jdbc.execute("CREATE TABLE wallet(user_id BIGINT,balance DECIMAL(12,2),frozen_amount DECIMAL(12,2))");
        jdbc.execute("CREATE TABLE `transaction`(user_id BIGINT,user_type VARCHAR(16))");
        for (String table : new String[]{"privacy_request","identity_verification","invite_code","user_coupon","user_game_info","user_favorite","player_follow"})
            jdbc.execute("CREATE TABLE " + table + "(user_id BIGINT)");
        jdbc.execute("CREATE TABLE player(openid VARCHAR(64))");
        jdbc.execute("CREATE TABLE invite_relation(inviter_id BIGINT,invitee_id BIGINT)");
        jdbc.execute("CREATE TABLE chat_session(id1 BIGINT,id2 BIGINT)");
        jdbc.execute("CREATE TABLE guest_user_link(registered_user_id BIGINT)");
        jdbc.execute("CREATE TABLE wechat_login_identity(id BIGINT AUTO_INCREMENT PRIMARY KEY,app_id VARCHAR(64) NOT NULL,user_id BIGINT NOT NULL,openid VARCHAR(128) NOT NULL,legacy_phone_guard CHAR(64),unionid VARCHAR(128),UNIQUE(app_id,openid),UNIQUE(app_id,user_id))");
        jdbc.execute("CREATE TABLE wechat_official_binding(user_type VARCHAR(16) NOT NULL,user_id BIGINT NOT NULL,openid VARCHAR(128) NOT NULL,PRIMARY KEY(user_type,user_id))");
        jdbc.execute("CREATE TABLE wechat_role_notice_recipient(app_id VARCHAR(64),user_type VARCHAR(16),user_id BIGINT,openid VARCHAR(128),PRIMARY KEY(app_id,user_type,user_id),UNIQUE(app_id,user_type,openid))");
        jdbc.update("INSERT INTO `user` VALUES(1,'oa-legacy','',0,0),(2,'h5:13800000002','13800000002',0,0)");
        jdbc.update("INSERT INTO wechat_login_identity(app_id,user_id,openid) VALUES(?,1,'wechat-source-01'),(?,2,'wechat-previous-01')", APP, APP);
        jdbc.update("INSERT INTO wechat_official_binding(user_type,user_id,openid) VALUES('USER',1,'wechat-source-01'),('USER',2,'wechat-previous-01'),('PLAYER',2,'wechat-previous-01')");
        var source = user(1L, "oa-legacy", "");
        var target = user(2L, "h5:13800000002", "13800000002");
        when(users.getOne(any())).thenReturn(source, target);
        when(users.getById(1L)).thenReturn(source);
        when(users.getById(2L)).thenReturn(target);
        loginStore = new WechatLoginIdentityStore(jdbc);
        service = new WechatIdentityService(jdbc, users, userMapper, mock(CrossModuleMapper.class),
                mock(InviteController.class), loginStore, tokens, loginPolicy, new DataSourceTransactionManager(db));
    }

    @Test void websiteAppReplacementNeverRevokesALegacyOfficialLogin() {
        loginStore.save("website-app", 2L, "wechat-source-01", null, true);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wechat_official_binding WHERE user_type='USER'", Integer.class)).isEqualTo(2);
        assertThat(loginStore.findOwner(APP, "wechat-source-01", false)).isEqualTo(1L);
    }

    @Test void missingOriginalPhonePreventsSelfServiceRelinkAndDetachEvenWithAnExistingSession() {
        jdbc.update("UPDATE wechat_login_identity SET legacy_phone_guard='BLOCKED' WHERE user_id=2");
        when(userMapper.manualWechatRecoveryRequired(2L)).thenReturn(1);
        when(users.getOne(any())).thenReturn(user(2L, "h5:fixture", "13800000002"));
        assertThatThrownBy(() -> service.detach(2L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.attachToExisting(2L, "0", "another-app", "other", "", "", "")).isInstanceOf(BusinessException.class);
        assertThat(loginStore.findOwner(APP,"wechat-previous-01",false)).isEqualTo(2L);
        verifyNoInteractions(tokens);
    }

    @Test void historicalUserBindingRequiresOriginalPhoneAndCannotIssueTwice() {
        var uid = 2L;
        String openid = "wechat-previous-01", phone = "13800000002";
        var claim = Map.of("source","2","sourceVersion","0","appId",APP,"openid",openid);
        jdbc.update("UPDATE wechat_login_identity SET legacy_phone_guard=? WHERE user_id=2",
                "c0f0ea384e14c31e157c52f8e68bcd4bbd94dc80539e73e59bc0ae7bc9d94e88");
        when(users.getOne(any())).thenReturn(user(uid, "h5:"+phone, phone));
        assertThat(service.signIfBound(APP, openid, "", "", "")).isNull();
        assertThatThrownBy(() -> service.checkOriginalPhone(claim, "13800000003")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.attachToExisting(uid, "0", APP, openid, "", "", "")).isInstanceOf(BusinessException.class);
        verifyNoInteractions(tokens);
        when(tokens.createToken(eq(uid), any(com.delta.common.enums.UserTypeEnum.class))).thenReturn("verified");
        assertThat(transaction.execute(st -> service.acceptOriginalPhone(claim, phone)).token()).isEqualTo("verified");
        assertThat(service.originalPhoneRequired(APP, openid)).isFalse();
        assertThatThrownBy(() -> transaction.execute(st -> service.acceptOriginalPhone(claim, phone))).isInstanceOf(BusinessException.class);
    }

    @Test void firstLoginFromUnverifiedAppAlwaysRequiresIndependentPhoneProof() {
        jdbc.update("UPDATE wechat_login_identity SET unionid='fixture-union' WHERE user_id=2");
        assertThat(service.signIfBound("another-app","fixture-new","fixture-union","","")).isNull();
        assertThat(service.findWechatAccount("another-app","fixture-new","fixture-union")).isNull();
        verifyNoInteractions(tokens);
    }

    @Test void confirmedIdentityOnlyMergeKeepsOriginalPhoneAccountAndReplacesWechat() {
        jdbc.update("INSERT INTO wallet VALUES (1,0,0),(2,25,1)");
        jdbc.update("INSERT INTO `order` VALUES(10,2)");
        when(tokens.createToken(eq(2L), any(com.delta.common.enums.UserTypeEnum.class))).thenReturn("signed-result");
        var result = transaction.execute(s -> service.merge(confirm));
        assertThat(result.userId()).isEqualTo(2L);
        assertThat(result.token()).isEqualTo("signed-result");
        assertThat(jdbc.queryForList("SELECT openid FROM wechat_login_identity WHERE user_id=2",String.class))
                .containsExactly("wechat-source-01");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wechat_official_binding WHERE user_type='USER' AND user_id IN (1,2)", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wechat_official_binding WHERE user_type='PLAYER' AND user_id=2", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT deleted FROM `user` WHERE id=1",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT user_id FROM `order` WHERE id=10",Long.class)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT balance FROM wallet WHERE user_id=2",java.math.BigDecimal.class)).isEqualByComparingTo("25");
        assertThat(jdbc.queryForList("SELECT auth_version FROM `user` ORDER BY id", Long.class)).containsExactly(1L, 1L);
    }

    @Test void detachRevokesBothNewLoginIdentityAndLegacyUserBindingWithoutBreakingNotices() {
        jdbc.update("INSERT INTO wechat_role_notice_recipient(app_id,user_type,user_id,openid) VALUES(?,'USER',2,'wechat-previous-01')", APP);
        when(loginPolicy.phoneEnabled()).thenReturn(true);
        when(users.getOne(any())).thenReturn(user(2L, "h5:13800000002", "13800000002"));

        service.detach(2L);

        assertThat(loginStore.hasAny(2L)).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wechat_official_binding WHERE user_type='USER' AND user_id=2", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wechat_official_binding WHERE user_type='PLAYER' AND user_id=2", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wechat_role_notice_recipient WHERE app_id=? AND user_type='USER' AND user_id=2", Integer.class, APP)).isEqualTo(1);
    }

    @Test void historicalOrderBlocksMergeWithoutChangingEitherBinding() {
        jdbc.update("INSERT INTO `order` VALUES(10,1)");
        assertThatThrownBy(() -> transaction.execute(s -> service.merge(confirm))).isInstanceOf(BusinessException.class);
        assertThat(jdbc.queryForList("SELECT openid FROM wechat_login_identity ORDER BY user_id",String.class))
                .containsExactly("wechat-source-01","wechat-previous-01");
        assertThat(jdbc.queryForObject("SELECT user_id FROM `order` WHERE id=10",Long.class)).isEqualTo(1L);
        verifyNoInteractions(tokens);
    }

    @Test void frozenFundsBlockTransferEvenWhenAvailableBalanceIsZero() {
        jdbc.update("INSERT INTO wallet VALUES(1,0,2)");
        assertThatThrownBy(() -> transaction.execute(s -> service.merge(confirm)))
                .isInstanceOfSatisfying(BusinessException.class, blocked -> assertThat(blocked.getCode()).isEqualTo(422));
        assertThat(jdbc.queryForList("SELECT openid FROM wechat_login_identity ORDER BY user_id", String.class))
                .containsExactly("wechat-source-01", "wechat-previous-01");
        assertThat(jdbc.queryForObject("SELECT frozen_amount FROM wallet WHERE user_id=1", java.math.BigDecimal.class))
                .isEqualByComparingTo("2");
        verifyNoInteractions(tokens);
    }

    @Test void protectedSourceCanBindAnUnusedPhoneWithoutMovingOrderOrWechat() {
        jdbc.update("INSERT INTO `order` VALUES(10,1)");
        when(users.getById(1L)).thenReturn(user(1L, "oa-legacy", ""));
        assertThatThrownBy(() -> service.checkTransferSource(confirm)).isInstanceOf(BusinessException.class);
        String unused = "13800000003";
        var result = transaction.execute(s -> service.bindNewPhone(confirm, unused));
        assertThat(result.userId()).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT phone FROM `user` WHERE id=1", String.class)).isEqualTo(unused);
        assertThat(jdbc.queryForObject("SELECT user_id FROM `order` WHERE id=10", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForList("SELECT openid FROM wechat_login_identity ORDER BY user_id", String.class))
                .containsExactly("wechat-source-01", "wechat-previous-01");
    }

    @Test void targetBindingChangedAfterOtpCannotBeOverwrittenByOldConfirmation() {
        jdbc.update("UPDATE wechat_login_identity SET openid='wechat-new-01' WHERE user_id=2");
        assertThatThrownBy(() -> transaction.execute(s -> service.merge(confirm))).isInstanceOf(BusinessException.class);
        assertThat(jdbc.queryForList("SELECT openid FROM wechat_login_identity ORDER BY user_id", String.class))
                .containsExactly("wechat-source-01", "wechat-new-01");
        verifyNoInteractions(tokens);
    }

    @Test void personalCenterReturnsPendingSourceWithoutMovingBindings() {
        jdbc.update("DELETE FROM wechat_login_identity WHERE user_id=2");
        when(users.getOne(any())).thenReturn(user(2L, "h5:13800000002", "13800000002"));
        when(users.getById(1L)).thenReturn(user(1L, "oa-legacy", ""));
        var pending = transaction.execute(s -> service.attachToExisting(2L, "0", APP, "wechat-source-01", "", "", ""));
        assertThat(pending.getId()).isEqualTo(1L);
        assertThat(jdbc.queryForList("SELECT user_id FROM wechat_login_identity", Long.class)).containsExactly(1L);
        verifyNoInteractions(tokens);
    }

    @Test void personalCenterCannotTakeWechatFromAnotherPhoneBoundAccount() {
        jdbc.update("DELETE FROM wechat_login_identity WHERE user_id=2");
        when(users.getOne(any())).thenReturn(user(2L, "h5:13800000002", "13800000002"));
        when(users.getById(1L)).thenReturn(user(1L, "oa-legacy", "13800000001"));
        assertThatThrownBy(() -> transaction.execute(s -> service.attachToExisting(2L, "0", APP, "wechat-source-01", "", "", "")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("其他正式账号");
        assertThat(jdbc.queryForList("SELECT user_id FROM wechat_login_identity", Long.class)).containsExactly(1L);
    }

    @Test void concurrentConfirmedTakeoversCanOnlyMoveWechatOnce() throws Exception {
        jdbc.update("INSERT INTO `user` VALUES(3,'h5:13800000003','13800000003',0,0)");
        when(users.getById(3L)).thenReturn(user(3L, "h5:13800000003", "13800000003"));
        jdbc.update("DELETE FROM wechat_login_identity WHERE user_id=2");
        jdbc.update("INSERT INTO wallet VALUES(1,0,0)");
        var first = new HashMap<>(confirm); first.put("targetWechat", "");
        var other = new HashMap<>(first); other.put("target", "3"); other.put("phone", "13800000003");
        doAnswer(call -> {
            var query = (com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<?>) call.getArgument(0);
            query.getSqlSegment();
            var id = query.getParamNameValuePairs().values().iterator().next();
            return jdbc.queryForObject("SELECT id,openid,phone,auth_version FROM `user` WHERE id=? FOR UPDATE", (rs,i) -> {
                var row = user(rs.getLong("id"), rs.getString("openid"), rs.getString("phone"));
                row.setAuthVersion(rs.getLong("auth_version"));
                return row;
            }, id);
        }).when(users).getOne(any());
        var ready = new CyclicBarrier(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var transfers = executor.invokeAll(java.util.List.of(
                    () -> tryTransfer(first, ready), () -> tryTransfer(other, ready)), 10, TimeUnit.SECONDS);
            assertThat(java.util.List.of(transfers.get(0).get(), transfers.get(1).get()))
                    .containsExactlyInAnyOrder(true, false);
            assertThat(jdbc.queryForList("SELECT user_id FROM wechat_login_identity", Long.class)).hasSize(1).allMatch(id -> id == 2L || id == 3L);
            verify(tokens, times(1)).createToken(anyLong(), any(com.delta.common.enums.UserTypeEnum.class));
        } finally { executor.shutdownNow(); }
    }

    private boolean tryTransfer(Map<String,String> proof, CyclicBarrier ready) throws Exception {
        ready.await(5, TimeUnit.SECONDS);
        try { transaction.execute(s -> service.merge(proof)); return true; }
        catch (BusinessException rejected) {
            assertThat(rejected.getCode()).isEqualTo(409);
            return false;
        }
    }

    @Test void noPhoneMeansNoUnbind() {
        assertThatThrownBy(() -> transaction.executeWithoutResult(s -> service.detach(1L)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("先绑定手机号");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wechat_login_identity",Integer.class)).isEqualTo(2);
    }

    @Test void cannotUnbindTheOnlyAvailablePrimaryLoginAndDetachPreservesNotifications() {
        jdbc.update("INSERT INTO wechat_role_notice_recipient VALUES(?,'USER',2,'wechat-previous-01')", APP);
        when(users.getOne(any())).thenReturn(user(2L, "oa-existing", "13800000002"));
        assertThatThrownBy(() -> transaction.executeWithoutResult(s -> service.detach(2L)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("未开放手机号登录");
        when(loginPolicy.phoneEnabled()).thenReturn(true);
        transaction.executeWithoutResult(s -> service.detach(2L));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wechat_login_identity WHERE user_id=2", Integer.class)).isZero();
        // 解绑登录微信绝不能影响公众号通知订阅
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wechat_role_notice_recipient WHERE user_type='USER' AND user_id=2", Integer.class)).isEqualTo(1);
    }

    @Test void playerOrAdminNotificationBindingNeverBlocksUserWechatLogin() {
        jdbc.update("INSERT INTO wechat_role_notice_recipient VALUES(?,'PLAYER',99,'oa-player-only')", APP);
        jdbc.update("INSERT INTO wechat_role_notice_recipient VALUES(?,'ADMIN',88,'oa-player-only')", APP);
        assertThatCode(() -> service.checkAvailableOpenidForUser(APP, "oa-player-only", 2L))
                .doesNotThrowAnyException();
    }

    @Test void verifiedSecondAppBindingCanSubsequentlySignInWithoutSms() {
        jdbc.update("UPDATE wechat_login_identity SET unionid='union-shared-01' WHERE user_id=2");
        when(users.getOne(any())).thenReturn(user(2L, "h5:13800000002", "13800000002"));
        when(tokens.createToken(eq(2L), any(com.delta.common.enums.UserTypeEnum.class))).thenReturn("web-qr-jwt");

        // Existing same-app binding represents the completed phone verification/link.
        jdbc.update("INSERT INTO wechat_login_identity(app_id,user_id,openid,unionid) VALUES('wx-open-web-app',2,'web-openid-99','union-shared-01')");
        var result = transaction.execute(s -> service.signIfBound("wx-open-web-app", "web-openid-99", "union-shared-01", "", ""));
        assertThat(result).isNotNull();
        assertThat(result.userId()).isEqualTo(2L);
        assertThat(result.token()).isEqualTo("web-qr-jwt");
        assertThat(jdbc.queryForObject("SELECT openid FROM wechat_login_identity WHERE app_id='wx-open-web-app' AND user_id=2", String.class))
                .isEqualTo("web-openid-99");
    }

    @Test void deletedUserBindingIsAutomaticallyReleasedOnRebind() {
        jdbc.update("INSERT INTO `user` VALUES(9,'oa-closed','13800000009',0,1)");
        jdbc.update("INSERT INTO wechat_login_identity(app_id,user_id,openid) VALUES(?, 9, 'oa-closed')", APP);
        jdbc.update("DELETE FROM wechat_login_identity WHERE user_id=2");
        when(users.getOne(any())).thenReturn(user(2L, "h5:13800000002", "13800000002"));
        var pending = transaction.execute(s -> service.attachToExisting(2L, "0", APP, "oa-closed", "", "", ""));
        assertThat(pending).isNull();
        assertThat(jdbc.queryForList("SELECT user_id FROM wechat_login_identity WHERE openid='oa-closed'", Long.class))
                .containsExactly(2L);
    }

    private static User user(long id,String openid,String phone) {
        User user=new User(); user.setId(id);user.setStatus(1);user.setOpenid(openid);user.setPhone(phone);return user;
    }
}
