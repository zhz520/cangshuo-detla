package com.delta.user.service;

import com.delta.user.dto.LoginResponse;
import com.delta.user.dto.PasswordLoginRequest;
import com.delta.user.dto.PasswordResetRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import java.util.function.Supplier;
import com.delta.common.domain.R;
import org.springframework.transaction.annotation.Transactional;
import com.delta.system.service.SysConfigService;
import com.delta.system.service.config.InstanceWebUrls;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class WebLoginPolicy {
    private final SysConfigService configs;

    public String primary() {
        return "WECHAT".equals(configs.getConfigValue("auth.primary_method", "PHONE").trim().toUpperCase(Locale.ROOT))
                ? "WECHAT" : "PHONE";
    }

    public boolean wechatConfigured() {
        return !configs.getConfigValue("wechat.official.app_id", "").isBlank()
                && !configs.getConfigValue("wechat.official.app_secret", "").isBlank()
                && !"********".equals(configs.getConfigValue("wechat.official.app_secret", "").trim());
    }

    public boolean wechatEnabled() {
        return enabled("auth.wechat.enabled", false) && wechatConfigured() && customerOrigin() != null;
    }

    public boolean wechatUserinfoEnabled() {
        return enabled("wechat.login.userinfo_enabled", true);
    }

    public boolean openWebQrConfigured() {
        return !configs.getConfigValue("wechat.open_web.app_id", "").isBlank()
                && !configs.getConfigValue("wechat.open_web.app_secret", "").isBlank()
                && !"********".equals(configs.getConfigValue("wechat.open_web.app_secret", "").trim());
    }

    public boolean openWebQrEnabled() {
        return enabled("wechat.open_web.enabled", false) && openWebQrConfigured() && customerOrigin() != null;
    }

    /** OPEN_WEB (微信开放平台网站应用 snsapi_login), BRIDGE_QR (服务号跨端确认扫码), or NONE. */
    public String wechatQrMode() {
        if (openWebQrEnabled()) return "OPEN_WEB";
        if (wechatEnabled()) return "BRIDGE_QR";
        return "NONE";
    }

    public boolean wechatQrEnabled() {
        return !"NONE".equals(wechatQrMode());
    }

    public boolean phoneEnabled() {
        // Preserve the legacy switch, except where it would remove the only primary fallback.
        return "PHONE".equals(primary()) || !wechatEnabled() || enabled("auth.phone.enabled", true);
    }

    // Some login-policy consumers only advertise enabled sign-in methods. Resolve credential
    // dependencies only when an enabled password command actually runs.
    @Autowired
    private ObjectProvider<PasswordCredentialService> credentials;

    @Transactional(rollbackFor = Exception.class)
    public R<Void> resetPassword(PasswordResetRequest request) {
        if (!passwordEnabled()) return R.fail(403, "密码登录已关闭");
        return credentials.getObject().resetPassword(request);
    }

    @Transactional(rollbackFor = Exception.class)
    public R<LoginResponse> passwordLogin(PasswordLoginRequest request, Supplier<String> remoteAddress, PasswordEncoder encoder) {
        if (!passwordEnabled()) return R.fail(403, "密码登录已关闭");
        return credentials.getObject().passwordLogin(request, remoteAddress.get(), encoder);
    }

    public boolean passwordEnabled() {
        return enabled("auth.password.enabled", true);
    }

    public String customerOrigin() {
        var domains = configs.currentWebUrls();
        String configured = domains.checked(InstanceWebUrls.CUSTOMER, configs.getConfigValue(InstanceWebUrls.CUSTOMER, ""));
        if (configured != null) return configured;
        // On a dirty/missing primary URL keep the __Host OAuth state cookie on the initiating registered host.
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            String sameHost = domains.requestOrigin(attributes.getRequest().getServerName());
            if (sameHost != null) return sameHost;
        }
        return domains.alternateOrigin(false, key -> configs.getConfigValue(key, ""));
    }

    private boolean enabled(String key, boolean fallback) {
        return "true".equalsIgnoreCase(configs.getConfigValue(key, Boolean.toString(fallback)));
    }
}
