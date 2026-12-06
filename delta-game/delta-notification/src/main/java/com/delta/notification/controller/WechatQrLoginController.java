package com.delta.notification.controller;

import com.delta.common.domain.R;
import com.delta.notification.service.WechatQrLoginService;
import com.delta.notification.service.WechatWebLoginService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/** 电脑端与非微信浏览器扫码微信登录接口（支持开放平台网站应用 qrconnect 与服务号跨端确认扫码）。 */
@RestController
@RequestMapping("/user/auth/wechat/qr")
@RequiredArgsConstructor
public class WechatQrLoginController {
    private static final String OPEN_WEB_COOKIE = "__Host-delta_wechat_qr_oauth";
    private static final String MOBILE_COOKIE = "__Host-delta_wechat_qr_mobile";

    private static final String CONFIRM_COOKIE = "__Host-delta_wechat_scan_proof";
    private final WechatQrLoginService service;
    private final com.delta.common.security.service.RateLimitService limits;
    private final jakarta.servlet.http.HttpServletRequest request;
    private void limit(String scope, int count) { limits.check("wx-qr:" + scope + ":" + request.getRemoteAddr(), count, 60); }

    public record StartRequest(String returnTo, String invite) {}
    public record ScanConfirmRequest(@NotBlank String scanId) {}
    public record ScanPollRequest(@NotBlank String scanId, @NotBlank String pollSecret) {}

    @PostMapping("/start")
    public R<Map<String, Object>> start(@RequestBody(required = false) StartRequest body,
                                        HttpServletResponse response) {
        noStore(response);
        limit("start", 30);
        var result = service.start(body == null ? null : body.returnTo(), body == null ? null : body.invite());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("mode", result.mode());
        data.put("expiresInSeconds", result.expiresInSeconds());
        if ("OPEN_WEB".equals(result.mode())) {
            cookie(response, OPEN_WEB_COOKIE, result.cookieState(), Duration.ofMinutes(5));
            data.put("authorizeUrl", result.authorizeUrl());
        } else {
            data.put("scanId", result.scanId());
            data.put("pollSecret", result.pollSecret());
            data.put("qrUrl", result.qrUrl());
        }
        return R.ok(data);
    }

    @GetMapping("/callback")
    public void openWebCallback(@RequestParam(required = false) String code,
                                @RequestParam(required = false) String state,
                                @CookieValue(name = OPEN_WEB_COOKIE, required = false) String browserState,
                                HttpServletResponse response) throws Exception {
        noStore(response);
        limit("callback", 60);
        String redirect;
        try {
            redirect = service.completeOpenWeb(code, state, browserState);
        } catch (Exception ignored) {
            redirect = service.failureRedirect();
        }
        response.sendRedirect(redirect);
    }

    @PostMapping("/status")
    public R<Map<String, Object>> status(@Valid @RequestBody ScanPollRequest body,
                                         HttpServletResponse response) {
        noStore(response);
        limit("poll", 240);
        return R.ok(service.pollStatus(body.scanId(), body.pollSecret()));
    }

    @GetMapping("/mobile-auth")
    public R<Map<String, String>> mobileAuth(@RequestParam String scanId, HttpServletResponse response) {
        noStore(response);
        limit("mobile", 30);
        WechatWebLoginService.Authorization auth = service.startMobileAuth(scanId);
        cookie(response, MOBILE_COOKIE, auth.state(), Duration.ofMinutes(5));
        return R.ok(Map.of("authorizeUrl", auth.url()));
    }

    @GetMapping("/mobile-callback")
    public void mobileCallback(@RequestParam(required = false) String code,
                               @RequestParam(required = false) String state,
                               @CookieValue(name = MOBILE_COOKIE, required = false) String browserState,
                               HttpServletResponse response) throws Exception {
        noStore(response);
        limit("callback", 60);
        String redirect = service.completeMobileAuth(code, state, browserState,
                value -> cookie(response, CONFIRM_COOKIE, value, Duration.ofMinutes(3)));
        response.sendRedirect(redirect);
    }

    @PostMapping("/confirm")
    public R<Map<String, String>> confirm(@Valid @RequestBody ScanConfirmRequest body,
            @CookieValue(name = CONFIRM_COOKIE, required = false) String proof, HttpServletResponse response) {
        noStore(response);
        limit("decision", 45);
        var result = service.confirmScan(body.scanId(), proof);
        cookie(response, CONFIRM_COOKIE, "", Duration.ZERO);
        return R.ok(result);
    }

    @PostMapping("/cancel")
    public R<Map<String, String>> cancel(@Valid @RequestBody ScanConfirmRequest body,
            @CookieValue(name = CONFIRM_COOKIE, required = false) String proof, HttpServletResponse response) {
        noStore(response);
        limit("decision", 45);
        var result = service.cancelScan(body.scanId(), proof);
        cookie(response, CONFIRM_COOKIE, "", Duration.ZERO);
        return R.ok(result);
    }

    private static void cookie(HttpServletResponse response, String name, String value, Duration duration) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(name, value)
                .secure(true).httpOnly(true).sameSite("Lax").path("/").maxAge(duration).build().toString());
    }

    private static void noStore(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Referrer-Policy", "no-referrer");
    }
}
