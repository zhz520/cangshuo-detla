package com.delta.notification.service;

import com.delta.common.exception.BusinessException;
import com.delta.common.redis.service.RedisService;
import com.delta.user.service.WebLoginPolicy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 电脑浏览器及微信外手机浏览器扫码登录服务：
 * 1) OPEN_WEB：若已配置微信开放平台网站应用，走官方 qrconnect (snsapi_login) 并支持 UnionID 关联同一账号；
 * 2) BRIDGE_QR：未配网站应用时自动使用服务号跨端确认扫码，手机微信扫码授权后须显式点击「确认登录」才向电脑端签发一次性票据。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WechatQrLoginService {
    private static final String OPEN_WEB_STATE = "wechat:qr:openweb:";
    private static final String SCAN_SESSION = "wechat:qr:scan:";
    private static final String MOBILE_STATE = "wechat:qr:mobile:";
    private static final String CONFIRM_PROOF = "wechat:qr:confirm:";
    private static final int SCAN_TTL_SECONDS = 180;

    private final WebLoginPolicy policy;
    private final OfficialWechatService officialWechat;
    private final WechatWebLoginService webLogin;
    private final RedisService redis;

    public record QrStart(String mode, String authorizeUrl, String cookieState,
                          String scanId, String pollSecret, String qrUrl, int expiresInSeconds) {}

    public QrStart start(String returnTo, String inviteCode) {
        String mode = policy.wechatQrMode();
        if ("NONE".equals(mode)) {
            throw new BusinessException(403, "微信扫码登录暂不可用，请使用手机号登录");
        }
        String target = safeReturn(returnTo);
        String invite = safeInvite(inviteCode);
        if ("OPEN_WEB".equals(mode)) {
            String appId = webLogin.openWebAppId();
            String state = nonce();
            Map<String, String> claim = new HashMap<>(Map.of("returnTo", target, "invite", invite, "appId", appId));
            redis.set(OPEN_WEB_STATE + state, claim, 5, TimeUnit.MINUTES);
            String redirect = webLogin.origin() + "/api/user/auth/wechat/qr/callback";
            String url = "https://open.weixin.qq.com/connect/qrconnect?appid=" + encode(appId)
                    + "&redirect_uri=" + encode(redirect)
                    + "&response_type=code&scope=snsapi_login&state=" + state + "#wechat_redirect";
            return new QrStart("OPEN_WEB", url, state, null, null, null, 300);
        }
        String appId = webLogin.appId();
        String scanId = nonce();
        String pollSecret = nonce();
        Map<String, String> session = new HashMap<>();
        session.put("status", "PENDING");
        session.put("pollSecret", pollSecret);
        session.put("returnTo", target);
        session.put("invite", invite);
        session.put("appId", appId);
        redis.set(SCAN_SESSION + scanId, session, SCAN_TTL_SECONDS, TimeUnit.SECONDS);
        String qrUrl = webLogin.origin() + "/login/wechat-scan?sid=" + scanId;
        return new QrStart("BRIDGE_QR", null, null, scanId, pollSecret, qrUrl, SCAN_TTL_SECONDS);
    }

    public String completeOpenWeb(String code, String state, String browserState) {
        if (!sameHex(state, browserState)) {
            throw new BusinessException(400, "微信扫码授权未完成，请重新扫码");
        }
        Map<String, String> claim = asMap(redis.getAndDelete(OPEN_WEB_STATE + state));
        if (claim == null || !policy.openWebQrEnabled() || !webLogin.openWebAppId().equals(claim.get("appId"))) {
            return webLogin.failureRedirect();
        }
        if (code == null || code.isBlank() || code.length() > 256) {
            return failureRedirect(claim.get("returnTo"));
        }
        try {
            var profile = officialWechat.exchangeOpenWebOAuth(claim.get("appId"), code, policy.wechatUserinfoEnabled());
            WechatWebLoginService.attachProfile(claim, profile);
            String ticket = webLogin.mintLoginTicket(claim);
            String target = claim.getOrDefault("returnTo", "/pages/login/index");
            return webLogin.origin() + "/#" + target + (target.contains("?") ? "&" : "?") + "wechat_ticket=" + ticket;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return failureRedirect(claim.get("returnTo"));
        } catch (Exception failed) {
            log.warn("微信开放平台网站扫码登录换取身份失败: errorType={}", failed.getClass().getSimpleName());
            return failureRedirect(claim.get("returnTo"));
        }
    }

    public Map<String, Object> pollStatus(String scanId, String pollSecret) {
        if (!validHex(scanId) || !validHex(pollSecret)) {
            throw new BusinessException(400, "扫码会话参数无效");
        }
        if (!policy.wechatEnabled()) {
            return Map.of("status", "EXPIRED");
        }
        Map<String, String> session = asMap(redis.get(SCAN_SESSION + scanId));
        if (session == null || !webLogin.appId().equals(session.get("appId"))) {
            return Map.of("status", "EXPIRED");
        }
        if (!sameHex(pollSecret, session.get("pollSecret"))) {
            throw new BusinessException(403, "扫码轮询凭据不匹配");
        }
        String status = session.getOrDefault("status", "PENDING");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", status);
        if ("CONFIRMED".equals(status)) {
            Map<String, String> consumed = asMap(redis.getAndDelete(SCAN_SESSION + scanId));
            if (consumed == null || !sameHex(pollSecret, consumed.get("pollSecret")) || consumed.get("ticket") == null) {
                return Map.of("status", "EXPIRED");
            }
            result.put("ticket", consumed.get("ticket"));
        }
        return result;
    }

    /** 手机微信扫码打开确认页后，先拉起公众号网页授权以确认微信身份（GET 不直接确认登录）。 */
    public WechatWebLoginService.Authorization startMobileAuth(String scanId) {
        if (!policy.wechatEnabled()) {
            throw new BusinessException(403, "微信登录暂不可用");
        }
        if (!validHex(scanId)) {
            throw new BusinessException(400, "二维码参数无效");
        }
        Map<String, String> session = asMap(redis.get(SCAN_SESSION + scanId));
        if (session == null || !webLogin.appId().equals(session.get("appId"))) {
            throw new BusinessException(410, "登录二维码已过期，请在电脑端刷新二维码");
        }
        String status = session.getOrDefault("status", "PENDING");
        if (!"PENDING".equals(status) && !"SCANNED".equals(status)) {
            throw new BusinessException(410, "该二维码已被使用或已取消，请在电脑端刷新");
        }
        String state = nonce();
        redis.set(MOBILE_STATE + state, Map.of("scanId", scanId, "appId", webLogin.appId()), 5, TimeUnit.MINUTES);
        String redirect = webLogin.origin() + "/api/user/auth/wechat/qr/mobile-callback";
        String scope = policy.wechatUserinfoEnabled() ? "snsapi_userinfo" : "snsapi_base";
        String url = "https://open.weixin.qq.com/connect/oauth2/authorize?appid=" + encode(webLogin.appId())
                + "&redirect_uri=" + encode(redirect)
                + "&response_type=code&scope=" + scope + "&state=" + state + "#wechat_redirect";
        return new WechatWebLoginService.Authorization(url, state);
    }

    /** 手机微信授权回调：仅进入 SCANNED 待确认状态并签发手机端一次性 confirmToken，绝不在 GET 中确认登录。 */
    public String completeMobileAuth(String code, String state, String browserState) {
        if (!sameHex(state, browserState)) {
            return mobileErrorUrl("授权校验已失效，请重新扫描电脑端二维码");
        }
        Map<String, String> mobileClaim = asMap(redis.getAndDelete(MOBILE_STATE + state));
        if (mobileClaim == null || !policy.wechatEnabled() || !webLogin.appId().equals(mobileClaim.get("appId"))) {
            return mobileErrorUrl("登录二维码已过期，请在电脑端刷新后重扫");
        }
        String scanId = mobileClaim.get("scanId");
        Map<String, String> session = asMap(redis.get(SCAN_SESSION + scanId));
        if (session == null || !webLogin.appId().equals(session.get("appId"))) {
            return mobileErrorUrl("登录二维码已过期，请在电脑端刷新后重扫");
        }
        if (code == null || code.isBlank() || code.length() > 256) {
            return mobileErrorUrl("微信授权未完成，请重新扫码");
        }
        try {
            var profile = officialWechat.exchangeWebLoginOAuth(webLogin.appId(), code, policy.wechatUserinfoEnabled());
            String confirmToken = nonce();
            Map<String, String> proof = new HashMap<>();
            proof.put("confirmToken", confirmToken);
            proof.put("appId", webLogin.appId());
            WechatWebLoginService.attachProfile(proof, profile);
            redis.set(CONFIRM_PROOF + scanId, proof, 120, TimeUnit.SECONDS);

            session.put("status", "SCANNED");
            redis.set(SCAN_SESSION + scanId, session, 120, TimeUnit.SECONDS);
            String nickParam = profile.nickname() == null || profile.nickname().isBlank()
                    ? "" : "&nick=" + encode(profile.nickname());
            return webLogin.origin() + "/login/wechat-scan?sid=" + scanId + "&confirm=" + confirmToken + nickParam;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return mobileErrorUrl("微信授权被中断，请重新扫码");
        } catch (Exception failed) {
            log.warn("跨端扫码手机授权换取身份失败: errorType={}", failed.getClass().getSimpleName());
            return mobileErrorUrl("微信授权失败，请重新扫码");
        }
    }

    /** 手机端用户显式点击「确认登录」后，为电脑端签发一次性 wechat_ticket。 */
    public Map<String, String> confirmScan(String scanId, String confirmToken) {
        if (!validHex(scanId) || !validHex(confirmToken)) {
            throw new BusinessException(400, "确认参数无效");
        }
        if (!policy.wechatEnabled()) {
            throw new BusinessException(403, "微信登录暂不可用");
        }
        Map<String, String> proof = asMap(redis.get(CONFIRM_PROOF + scanId));
        if (proof == null || !webLogin.appId().equals(proof.get("appId"))
                || !sameHex(confirmToken, proof.get("confirmToken"))) {
            throw new BusinessException(410, "确认凭据已失效，请重新扫描电脑端二维码");
        }
        Map<String, String> consumedProof = asMap(redis.getAndDelete(CONFIRM_PROOF + scanId));
        if (consumedProof == null || !sameHex(confirmToken, consumedProof.get("confirmToken"))) {
            throw new BusinessException(410, "确认凭据已使用，请勿重复提交");
        }
        Map<String, String> session = asMap(redis.get(SCAN_SESSION + scanId));
        if (session == null || !webLogin.appId().equals(session.get("appId"))
                || !"SCANNED".equals(session.get("status"))) {
            throw new BusinessException(410, "登录二维码已失效，请在电脑端刷新");
        }
        Map<String, String> loginClaim = new HashMap<>();
        loginClaim.put("appId", consumedProof.get("appId"));
        loginClaim.put("openid", consumedProof.get("openid"));
        loginClaim.put("returnTo", session.getOrDefault("returnTo", "/pages/login/index"));
        loginClaim.put("invite", session.getOrDefault("invite", ""));
        if (consumedProof.containsKey("unionid")) loginClaim.put("unionid", consumedProof.get("unionid"));
        if (consumedProof.containsKey("nickname")) loginClaim.put("nickname", consumedProof.get("nickname"));
        if (consumedProof.containsKey("headimgurl")) loginClaim.put("headimgurl", consumedProof.get("headimgurl"));

        String ticket = webLogin.mintLoginTicket(loginClaim);
        session.put("status", "CONFIRMED");
        session.put("ticket", ticket);
        redis.set(SCAN_SESSION + scanId, session, 90, TimeUnit.SECONDS);
        return Map.of("status", "CONFIRMED");
    }

    public Map<String, String> cancelScan(String scanId, String confirmToken) {
        if (!validHex(scanId) || !validHex(confirmToken)) {
            throw new BusinessException(400, "取消参数无效");
        }
        Map<String, String> proof = asMap(redis.get(CONFIRM_PROOF + scanId));
        if (proof != null && sameHex(confirmToken, proof.get("confirmToken"))) {
            redis.delete(CONFIRM_PROOF + scanId);
            Map<String, String> session = asMap(redis.get(SCAN_SESSION + scanId));
            if (session != null && webLogin.appId().equals(session.get("appId"))) {
                session.put("status", "CANCELLED");
                redis.set(SCAN_SESSION + scanId, session, 60, TimeUnit.SECONDS);
            }
        }
        return Map.of("status", "CANCELLED");
    }

    public String failureRedirect() {
        return webLogin.failureRedirect();
    }

    private String mobileErrorUrl(String message) {
        return webLogin.origin() + "/login/wechat-scan?error=" + encode(message);
    }

    private String failureRedirect(String returnTo) {
        String path = returnTo == null || returnTo.isBlank() ? "/pages/login/index" : returnTo;
        return webLogin.origin() + "/#" + path + (path.contains("?") ? "&" : "?") + "wechat_error=1";
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> asMap(Object value) {
        if (!(value instanceof Map<?, ?> raw)) return null;
        return new HashMap<>((Map<String, String>) raw);
    }

    private static boolean validHex(String value) {
        return value != null && value.matches("[a-f0-9]{32}");
    }

    private static boolean sameHex(String left, String right) {
        return validHex(left) && validHex(right)
                && MessageDigest.isEqual(left.getBytes(StandardCharsets.US_ASCII), right.getBytes(StandardCharsets.US_ASCII));
    }

    private static String nonce() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static String safeReturn(String value) {
        String path = value == null || value.isBlank() ? "/pages/login/index" : value.trim();
        if (path.length() > 512 || !path.matches("^/pages/login/index(?:\\?[^#\\\\\\r\\n]*)?$")) {
            throw new BusinessException(400, "登录回跳地址无效");
        }
        return path;
    }

    private static String safeInvite(String value) {
        String invite = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        if (!invite.isEmpty() && !invite.matches("[A-Z2-9]{8}")) {
            throw new BusinessException(400, "邀请码格式不正确");
        }
        return invite;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
