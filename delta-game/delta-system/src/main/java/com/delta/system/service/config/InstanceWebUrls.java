package com.delta.system.service.config;

import com.delta.common.exception.BusinessException;
import com.delta.common.tenant.TenantHosts;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/** Immutable domain policy for one instance. Never retain it across tenants or authority updates. */
public record InstanceWebUrls(List<String> domains) {
    public interface Source { InstanceWebUrls currentWebUrls(); }

    public static final String CUSTOMER = "site.customer_web_url", STAFF = "site.staff_web_url";
    public static final String CUSTOMER_CALLBACK = "wechat.official.redirect_url", STAFF_CALLBACK = "wechat.official.staff_redirect_url";
    public static final String PAY_ORIGIN = "wx.pay.official-return-origin";
    public static final InstanceWebUrls NONE = new InstanceWebUrls(List.of());

    public InstanceWebUrls {
        domains = domains.stream().map(InstanceWebUrls::domainRule).filter(s -> !s.isEmpty()).distinct().toList();
    }

    private static String domainRule(String rule) {
        if (rule == null) return "";
        try {
            return rule.startsWith("*.") ? "*." + TenantHosts.normalize(rule.substring(2)) : TenantHosts.normalize(rule);
        } catch (IllegalArgumentException invalid) { return ""; }
    }

    public boolean permits(String host) {
        String lower = host.toLowerCase(Locale.ROOT);
        return domains.stream().anyMatch(rule -> rule.startsWith("*.") ? lower.endsWith(rule.substring(1)) : rule.equals(lower));
    }

    public static boolean protectedKey(String key) {
        return CUSTOMER.equals(key) || STAFF.equals(key) || CUSTOMER_CALLBACK.equals(key) || STAFF_CALLBACK.equals(key);
    }

    public static final class InvalidUrl extends BusinessException {
        private InvalidUrl(String message) { super(400, message); }
    }

    public String forSave(String key, String value) {
        if (value.isBlank()) return ""; // Clearing an optional URL does not register any host.
        String url = checked(key, value);
        if (url == null) {
            String format = isOrigin(key) ? "不含路径的 HTTPS 站点地址" : "不含查询参数和片段的 HTTPS 回调页";
            throw new InvalidUrl(key + " 必须是当前实例已登记域名下的" + format + "；允许域名："
                    + (domains.isEmpty() ? "无，请先登记当前实例域名" : String.join("、", domains)));
        }
        return url;
    }

    private static boolean isOrigin(String key) {
        return CUSTOMER.equals(key) || STAFF.equals(key) || PAY_ORIGIN.equals(key);
    }

    public String checked(String key, String raw) {
        if (raw == null || raw.isBlank() || raw.length() > 10000) return null;
        try {
            URI uri = URI.create(raw.trim());
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || !permits(host)
                    || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || uri.getRawAuthority().endsWith(":") || uri.getPort() == 0 || uri.getPort() > 65535) return null;
            String path = uri.getRawPath();
            if (isOrigin(key) && !path.isEmpty() && !"/".equals(path)) return null;
            String origin = "https://" + uri.getRawAuthority().toLowerCase(Locale.ROOT);
            // Normalize the old staff route in the path only; never rewrite the registered authority.
            if (STAFF_CALLBACK.equals(key)) path = path.replace("/mobile/wechat-binding", "/h5/wechat-binding");
            return isOrigin(key) ? origin : origin + path;
        } catch (IllegalArgumentException invalid) { return null; }
    }

    /** Never substitute a staff-configured URL for a customer origin or conversely. */
    public String configuredOrigin(boolean staff, Function<String,String> read) {
        String key = staff ? STAFF : CUSTOMER;
        String origin = checked(key, read.apply(key));
        return origin != null ? origin : alternateOrigin(staff, read);
    }

    public String alternateOrigin(boolean staff, Function<String,String> read) {
        for (String key : staff ? List.of(STAFF_CALLBACK) : List.of(CUSTOMER_CALLBACK, PAY_ORIGIN)) {
            String url = checked(key, read.apply(key));
            if (url != null) return "https://" + URI.create(url).getRawAuthority();
        }
        return null;
    }

    /** Request metadata can select an exact registered host, never expand a wildcard or add a host. */
    public String requestOrigin(String serverName) {
        if (serverName == null) return null;
        String host = serverName.toLowerCase(Locale.ROOT);
        return !host.startsWith("*.") && domains.contains(host) ? "https://" + host : null;
    }
}
