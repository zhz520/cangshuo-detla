package com.delta.notification.service;

import com.delta.common.exception.BusinessException;
import com.delta.common.redis.service.RedisService;
import com.delta.user.service.WebLoginPolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WechatQrLoginServiceTest {
    final Map<String, Object> cache = new ConcurrentHashMap<>();
    final WebLoginPolicy policy = mock(WebLoginPolicy.class);
    final OfficialWechatService official = mock(OfficialWechatService.class);
    final WechatWebLoginService webLogin = mock(WechatWebLoginService.class);
    final RedisService redis = mock(RedisService.class);
    WechatQrLoginService service;

    @BeforeEach
    void setup() {
        when(policy.wechatEnabled()).thenReturn(true);
        when(policy.wechatUserinfoEnabled()).thenReturn(true);
        when(policy.wechatQrMode()).thenReturn("BRIDGE_QR");
        when(webLogin.appId()).thenReturn("wx-oa-app");
        when(webLogin.openWebAppId()).thenReturn("wx-web-app");
        when(webLogin.origin()).thenReturn("https://shop.example.com");
        when(webLogin.mintLoginTicket(anyMap())).thenReturn("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        doAnswer(inv -> { cache.put(inv.getArgument(0), inv.getArgument(1)); return null; })
                .when(redis).set(anyString(), any(), anyLong(), any(TimeUnit.class));
        when(redis.get(anyString())).thenAnswer(inv -> cache.get(inv.getArgument(0)));
        when(redis.getAndDelete(anyString())).thenAnswer(inv -> cache.remove(inv.getArgument(0)));
        doAnswer(inv -> { cache.remove(inv.getArgument(0)); return true; }).when(redis).delete(anyString());
        when(redis.replaceKeepingExpiry(anyString(), any(), any())).thenAnswer(i ->
                cache.replace((String)i.getArgument(0), (Object)i.getArgument(1), (Object)i.getArgument(2)));
        service = new WechatQrLoginService(policy, official, webLogin, redis);
    }

    @Test
    void bridgeQrRequiresExplicitMobilePostConfirmAndDeliversTicketOnceToPoller() throws Exception {
        var started = service.start(null, "ABCD2345");
        assertThat(started.mode()).isEqualTo("BRIDGE_QR");
        assertThat(started.qrUrl()).isEqualTo("https://shop.example.com/login/wechat-scan?sid=" + started.scanId());
        assertThat(started.qrUrl()).doesNotContain(started.pollSecret());

        // Wrong pollSecret must be rejected
        assertThatThrownBy(() -> service.pollStatus(started.scanId(), "00000000000000000000000000000000"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(403));

        assertThat(service.pollStatus(started.scanId(), started.pollSecret())).containsEntry("status", "PENDING");

        // Phone scans QR -> starts mobile OAuth
        var mobileAuth = service.startMobileAuth(started.scanId());
        assertThat(mobileAuth.url()).contains("scope=snsapi_userinfo", "api%2Fuser%2Fauth%2Fwechat%2Fqr%2Fmobile-callback");

        when(official.exchangeWebLoginOAuth("wx-oa-app", "wx-code-1", true))
                .thenReturn(new WechatProfileSyncService.WechatProfile("openid-scan-1", "union-scan-1", "扫码玩家", "https://thirdwx.qlogo.cn/a/132"));

        // GET callback transitions ONLY to SCANNED (never CONFIRMED!)
        var cookie = new java.util.concurrent.atomic.AtomicReference<String>();
        service.completeMobileAuth(null, mobileAuth.state(), mobileAuth.state(), cookie::set);
        assertThat(cookie.get()).isNull();
        String confirmUrl = service.completeMobileAuth("wx-code-1", mobileAuth.state(), mobileAuth.state(), cookie::set);
        String confirmToken = cookie.get();
        assertThat(confirmToken).matches("[0-9a-f]{32}");
        assertThat(confirmUrl).endsWith("?sid=" + started.scanId() + "&ready=1").doesNotContain(confirmToken, started.pollSecret());
        assertThat(service.pollStatus(started.scanId(), started.pollSecret()))
                .containsEntry("status", "SCANNED")
                .doesNotContainKey("ticket");

        // Phone explicitly clicks POST confirm -> mints one-time ticket
        service.confirmScan(started.scanId(), confirmToken);
        // Replay confirm fails
        assertThatThrownBy(() -> service.confirmScan(started.scanId(), confirmToken))
                .isInstanceOf(BusinessException.class);

        // PC poll consumes ticket ONCE
        var confirmed = service.pollStatus(started.scanId(), started.pollSecret());
        assertThat(confirmed).containsEntry("status", "CONFIRMED").containsEntry("ticket", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        assertThat(service.pollStatus(started.scanId(), started.pollSecret())).containsEntry("status", "EXPIRED");
    }

    @Test
    void openWebModeBuildsQrConnectUrlAndExchangesOpenWebCode() throws Exception {
        when(policy.wechatQrMode()).thenReturn("OPEN_WEB");
        when(policy.openWebQrEnabled()).thenReturn(true);
        var started = service.start(null, "");
        assertThat(started.mode()).isEqualTo("OPEN_WEB");
        assertThat(started.authorizeUrl()).contains("https://open.weixin.qq.com/connect/qrconnect", "scope=snsapi_login", "appid=wx-web-app");

        when(official.exchangeOpenWebOAuth("wx-web-app", "openweb-code", true))
                .thenReturn(new WechatProfileSyncService.WechatProfile("web-openid-1", "union-shared-1", "电脑玩家", "https://thirdwx.qlogo.cn/b/132"));
        service.completeOpenWeb(null, started.cookieState(), started.cookieState());
        String redirect = service.completeOpenWeb("openweb-code", started.cookieState(), started.cookieState());
        assertThat(redirect).contains("wechat_ticket=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
    }
}
