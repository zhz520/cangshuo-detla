package com.delta.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.utils.ProductDetailMedia;
import com.delta.system.entity.SysConfig;
import com.delta.system.service.config.InstanceWebUrls;
import com.delta.system.service.config.BannerSetting;
import com.delta.system.service.config.SiteFont;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** The public /site projection. Read only its allowlist, without warming a config or response cache. */
public final class PublicSiteSettings {
    private PublicSiteSettings() {}

    private static final String AGE_POLICY_KEY = "auth.age_confirmation.enabled";
    private static final String AGE_POLICY_FIELD = "age_confirmation_enabled";

    // A null fallback means this optional branding key was absent from the legacy response.
    private record Field(String source, String output, String fallback) {}
    private static final List<Field> FIELDS = List.of(
            new Field("site_name", "site_name", null),
            new Field("site_subtitle", "site_subtitle", null),
            new Field("site_logo", "site_logo", null),
            new Field("site_admin_title", "site_admin_title", null),
            new Field("site.staff_web_url", "site.staff_web_url", null),
            new Field("player.deposit_required", "player_deposit_required", "true"),
            new Field("player.deposit_amount", "player_deposit_amount", "100"),
            new Field("order.purchase_enabled", "order_purchase_enabled", "true"),
            new Field("order.contact_purchase_enabled", "order_contact_purchase_enabled", "false"),
            new Field("order.guest_checkout_enabled", "order_guest_checkout_enabled", "false"),
            new Field("player.directory.enabled", "player_directory_enabled", "true"),
            new Field("wx.pay.enabled", "wx_pay_enabled", "false"),
            new Field("wx.pay.miniapp-enabled", "wx_pay_miniapp_enabled", "true"),
            new Field("wx.pay.h5-enabled", "wx_pay_h5_enabled", "false"),
            new Field("chat.sms_remind.enabled", "chat_sms_remind_enabled", "true"),
            new Field(AGE_POLICY_KEY, AGE_POLICY_FIELD, "false"),
            new Field("notice.popup_every_visit", "notice_popup_every_visit", "true"),
            new Field("site.tech_support_text", "tech_support_text", "KK云网络提供技术支持"),
            new Field("site.tech_support_url", "tech_support_url", ""),
            new Field("site.staff_web_url", "staff_web_url", ""),
            new Field("site.customer_web_url", "customer_web_url", ""),
            new Field("customer_service.mode", "customer_service_mode", "internal"),
            new Field("customer_service.external_url", "customer_service_external_url", ""),
            new Field("customer_service.home_icon_visible", "customer_service_home_icon_visible", "true"),
            new Field("identity.prompt_mode", "identity_prompt_mode", "OFF"),
            new Field("order.cooperation.enabled", "order_cooperation_enabled", "true"),
            new Field("marketing.coupon.issue_enabled", "coupon_issue_enabled", "false"),
            new Field("marketing.coupon.redeem_enabled", "coupon_redeem_enabled", "true"));
    private static final List<String> READ_KEYS = Stream.of(FIELDS.stream().map(Field::source),
            Stream.of(BannerSetting.values()).map(BannerSetting::key),
            Stream.of(SiteFont.KEY, ProductDetailMedia.SITE_KEY, ProductDetailMedia.CARD_SITE_KEY, "settlement.commission_rate", "player.deposit_mode", "wx.pay.official-enabled", InstanceWebUrls.CUSTOMER_CALLBACK,
                    InstanceWebUrls.STAFF_CALLBACK, InstanceWebUrls.PAY_ORIGIN)).flatMap(keys -> keys).distinct().toList();
    private static final List<String> OFFICIAL_REQUIREMENTS = List.of(
            "wx.pay.official-appid", "wx.pay.official-appsecret", "wx.pay.official-return-origin");

    public static Map<String, String> read(SysConfigService configs) {
        var values = new HashMap<String, String>();
        configs.list(new LambdaQueryWrapper<SysConfig>()
                .select(SysConfig::getConfigKey, SysConfig::getConfigValue)
                .in(SysConfig::getConfigKey, READ_KEYS)).forEach(row -> {
            if (row.getConfigValue() != null) values.put(row.getConfigKey(), row.getConfigValue());
        });
        // Keep the public projections on the same tenant-checked destinations, without reading secrets or Redis.
        if (Stream.of(InstanceWebUrls.CUSTOMER, InstanceWebUrls.STAFF, InstanceWebUrls.CUSTOMER_CALLBACK,
                InstanceWebUrls.STAFF_CALLBACK, InstanceWebUrls.PAY_ORIGIN).anyMatch(key -> !values.getOrDefault(key, "").isBlank())) {
            var domains = configs.currentWebUrls();
            for (boolean staff : List.of(false, true)) {
                String key = staff ? InstanceWebUrls.STAFF : InstanceWebUrls.CUSTOMER;
                String origin = domains.configuredOrigin(staff, values::get);
                if (origin != null || values.containsKey(key)) values.put(key, origin == null ? "" : origin);
            }
        }
        var site = new LinkedHashMap<String, String>();
        for (var field : FIELDS) {
            String value = values.getOrDefault(field.source(), field.fallback());
            if (value != null) site.put(field.output(), value);
        }
        for (var banner : BannerSetting.values()) site.put(banner.key(), banner.read(values.get(banner.key())));
        site.put(SiteFont.KEY, SiteFont.read(values.get(SiteFont.KEY)));
        site.put(ProductDetailMedia.PUBLIC_KEY, ProductDetailMedia.readDefault(values.get(ProductDetailMedia.SITE_KEY)));
        site.put(ProductDetailMedia.CARD_PUBLIC_KEY, ProductDetailMedia.readDefault(values.get(ProductDetailMedia.CARD_SITE_KEY)));
        String commission = values.getOrDefault("settlement.commission_rate", "0.1");
        try {
            site.put("player_commission_rate", String.valueOf((int) Math.round(Double.parseDouble(commission) * 100)));
        } catch (NumberFormatException ignored) {
            site.put("player_commission_rate", "10");
        }
        site.put("player_deposit_mode", values.getOrDefault("player.deposit_mode",
                "true".equalsIgnoreCase(site.get("player_deposit_required")) ? "REQUIRED" : "NONE"));
        // Only a count leaves the database, never the credential values themselves.
        boolean officialReady = "true".equalsIgnoreCase(values.get("wx.pay.official-enabled"))
                && configs.count(new LambdaQueryWrapper<SysConfig>().in(SysConfig::getConfigKey, OFFICIAL_REQUIREMENTS)
                        .apply("config_value REGEXP {0}", "\\S")) == OFFICIAL_REQUIREMENTS.size();
        site.put("wx_pay_official_enabled", Boolean.toString(officialReady));
        return site;
    }

    /** 仅查询当前租户的准入开关；不走缓存，改动后下一次导航可立即读到。 */
    public static Map<String, String> readAgePolicy(SysConfigService configs) {
        SysConfig row = configs.getOne(new LambdaQueryWrapper<SysConfig>()
                .select(SysConfig::getConfigValue).eq(SysConfig::getConfigKey, AGE_POLICY_KEY));
        return Map.of(AGE_POLICY_FIELD, row == null || row.getConfigValue() == null
                ? "false" : row.getConfigValue());
    }

    /** The detail response includes the current tenant default, without a second client request. */
    public static String readProductDetailMedia(SysConfigService configs) {
        SysConfig row = configs.getOne(new LambdaQueryWrapper<SysConfig>()
                .select(SysConfig::getConfigValue).eq(SysConfig::getConfigKey, ProductDetailMedia.SITE_KEY));
        return ProductDetailMedia.readDefault(row == null ? null : row.getConfigValue());
    }
}
