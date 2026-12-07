package com.delta.notification.service;

import com.delta.common.file.service.FileService;
import com.delta.user.entity.User;
import com.delta.user.service.UserService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import okhttp3.Call;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class WechatProfileSyncServiceTest {
    private JdbcTemplate jdbc;
    private UserService users;
    private FileService files;
    private Call.Factory http;
    private WechatProfileSyncService service;

    @BeforeEach
    void setup() {
        var ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:wx-profile-" + UUID.randomUUID() + ";MODE=MySQL;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE `user`(id BIGINT PRIMARY KEY, nickname VARCHAR(64), avatar VARCHAR(512), deleted INT DEFAULT 0)");
        jdbc.execute("CREATE TABLE user_profile_review(user_id BIGINT, requested_nickname VARCHAR(64), status VARCHAR(20))");
        jdbc.execute("CREATE TABLE operation_log(module VARCHAR(50), target_type VARCHAR(50), target_id BIGINT, operation VARCHAR(50), detail VARCHAR(255))");
        users = mock(UserService.class);
        files = mock(FileService.class);
        http = mock(Call.Factory.class);
        service = new WechatProfileSyncService(jdbc, users, files, http);
    }

    @Test
    void sanitizesAvatarHostsAndRejectsSsrfTargets() {
        assertThat(WechatProfileSyncService.sanitizeAvatarUrl("http://thirdwx.qlogo.cn/mmopen/abc/132"))
                .isEmpty();
        assertThat(WechatProfileSyncService.sanitizeAvatarUrl("https://wx.qlogo.cn/mmopen/abc/0"))
                .isEqualTo("https://wx.qlogo.cn/mmopen/abc/0");
        assertThat(WechatProfileSyncService.sanitizeAvatarUrl("https://127.0.0.1/avatar.jpg")).isEmpty();
        assertThat(WechatProfileSyncService.sanitizeAvatarUrl("https://evil.com/thirdwx.qlogo.cn.jpg")).isEmpty();
        assertThat(WechatProfileSyncService.sanitizeAvatarUrl("https://thirdwx.qlogo.cn:8443/a.jpg")).isEmpty();
    }

    @Test
    void fillsDefaultProfileAndStoresAvatarLocallyWithoutOverwritingCustomProfile() throws Exception {
        jdbc.update("INSERT INTO `user` VALUES(1, '用户1234', '', 0)");
        jdbc.update("INSERT INTO `user` VALUES(2, '我自己改的昵称', '/file/2026/12/06/my-avatar.png', 0)");

        User defaultUser = new User();
        defaultUser.setId(1L); defaultUser.setNickname("用户1234"); defaultUser.setAvatar(""); defaultUser.setIsGuest(0);
        User customUser = new User();
        customUser.setId(2L); customUser.setNickname("我自己改的昵称"); customUser.setAvatar("/file/2026/12/06/my-avatar.png"); customUser.setIsGuest(0);
        when(users.getById(1L)).thenReturn(defaultUser);
        when(users.getById(2L)).thenReturn(customUser);

        byte[] jpegBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F', 0, 1, 1, 0, 0, 1};
        var call = mock(Call.class);
        when(http.newCall(any())).thenReturn(call);
        var image = new Response.Builder().request(new Request.Builder().url("https://thirdwx.qlogo.cn/a").build())
                .protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(ResponseBody.create(null, jpegBytes)).build();
        when(call.execute()).thenReturn(image);
        when(files.uploadImageBytes(any(byte[].class), eq("wx-avatar.jpg"))).thenReturn("/file/2026/12/06/saved-wx.jpg");

        service.applyIfEligible(1L, "微信大神", "https://thirdwx.qlogo.cn/mmopen/valid/132", true);
        assertThat(jdbc.queryForObject("SELECT nickname FROM `user` WHERE id=1", String.class)).isEqualTo("微信大神");
        assertThat(jdbc.queryForObject("SELECT avatar FROM `user` WHERE id=1", String.class)).isEqualTo("/file/2026/12/06/saved-wx.jpg");

        service.applyIfEligible(2L, "新微信名", "https://thirdwx.qlogo.cn/mmopen/valid/132");
        assertThat(jdbc.queryForObject("SELECT nickname FROM `user` WHERE id=2", String.class)).isEqualTo("我自己改的昵称");
        assertThat(jdbc.queryForObject("SELECT avatar FROM `user` WHERE id=2", String.class)).isEqualTo("/file/2026/12/06/my-avatar.png");
        verify(files, times(1)).uploadImageBytes(any(byte[].class), anyString());
    }

    @Test
    void appliesRealWechatNameToLegacyDefaultsButPreservesReviewAndAdminSelections() {
        var previousNames = java.util.List.of("冒险家5920", "微信用户", "用户202612", "冒险家592", "玩家4321", "极光9876", "勇者1970", "用户9999", "星辰2026");
        for (int i = 0; i < previousNames.size(); i++) {
            long id = i + 1L;
            String previousName = previousNames.get(i);
            jdbc.update("INSERT INTO `user`(id,nickname) VALUES(?,?)", id, previousName);
            var user = new User();
            user.setNickname(previousName);
            when(users.getById(id)).thenReturn(user);
        }
        jdbc.update("INSERT INTO user_profile_review VALUES(5,'玩家4321','APPROVED'),(6,'极光9875','PENDING'),(9,NULL,'APPROVED')");
        jdbc.update("INSERT INTO operation_log VALUES('user','user',7,'编辑用户', ?),('user','user',8,'新增用户',NULL)",
                "{\"after\":{\"nicknameChanged\":true}}");

        service.applyIfEligible(1L, "玩家8888", "");
        assertThat(jdbc.queryForObject("SELECT nickname FROM `user` WHERE id=1", String.class)).isEqualTo("冒险家5920");
        for (long id = 1L; id <= previousNames.size(); id++) service.applyIfEligible(id, "我的微信昵称", "");

        assertThat(jdbc.queryForList("SELECT nickname FROM `user` ORDER BY id", String.class))
                .containsExactly("我的微信昵称", "我的微信昵称", "我的微信昵称", "冒险家592",
                        "玩家4321", "极光9876", "勇者1970", "用户9999", "我的微信昵称");
    }
}
