package com.delta.system.service.config;

import com.delta.common.exception.BusinessException;

import java.util.Set;

/** Visibility, write permissions and value rules for the generic admin settings editor. */
final class ConfigValueRules {
    static final String MASK = "********";
    private static final Set<String> SECRETS = Set.of("wx.pay.api-v3-key", "wx.pay.official-appsecret",
            "sms.aliyun.access_key_secret", "sms.gateway.secret", "risk.media.token",
            "wechat.official.app_secret", "email.notifications.password");

    private ConfigValueRules() {}

    static boolean secret(String key) { return key != null && SECRETS.contains(key); }

    static boolean dedicated(String key) {
        return key != null && (key.startsWith("sms.gateway.") || key.startsWith("sms.notification.templates.")
                || key.startsWith("sms.aliyun.template_code.") || key.startsWith("sms.aliyun.access_key_")
                || Set.of("sms.aliyun.enabled", "sms.aliyun.endpoint", "sms.aliyun.sign_name",
                "sms.aliyun.otp_enabled", "sms.provider.mode", "identity.auto.enabled",
                "identity.auto.attempt_limit_enabled", "identity.auto.max_failed_attempts",
                "identity.auto.failed_window_hours", "identity.auto.lock_hours").contains(key));
    }

    static String normalize(String key, String value) {
        value = validatePaymentAndAccountRules(key, value);
        validateNotificationAndRiskRules(key, value);
        value = normalizeSiteLinks(key, value);
        validateOperationalRules(key, value);
        return value;
    }

    private static String validatePaymentAndAccountRules(String key, String value) {
        if(value.length()>10000) throw new BusinessException(400,"配置内容过长");
        if("wx.pay.api-v3-key".equals(key) && !value.isEmpty() && value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length!=32)
            throw new BusinessException(400,"微信API v3密钥须为32字节");
        if("wx.pay.official-return-origin".equals(key) && !value.isBlank())try{
            var uri=java.net.URI.create(value.trim());
            if(!"https".equalsIgnoreCase(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null||uri.getQuery()!=null||uri.getFragment()!=null
                    ||(uri.getPath()!=null&&!uri.getPath().isEmpty()&&!"/".equals(uri.getPath())))throw new IllegalArgumentException();
            value=uri.getScheme().toLowerCase()+"://"+uri.getRawAuthority();
        }catch(Exception e){throw new BusinessException(400,"公众号支付站点 Origin 须是不含路径的 HTTPS 地址");}
        if(Set.of("settlement.commission_rate","settlement.cs_rate").contains(key)) {
            try {var n=new java.math.BigDecimal(value);if(n.signum()<0 || n.compareTo(java.math.BigDecimal.ONE)>0) throw new IllegalArgumentException();}
            catch(Exception e){throw new BusinessException(400,"抽佣比例须在0至1之间");}
        }
        if("settlement.hold_hours".equals(key)) {
            try {int n=Integer.parseInt(value);if(n<0||n>720)throw new IllegalArgumentException();}
            catch(Exception e){throw new BusinessException(400,"售后观察期须为0至720小时");}
        }
        if("wechat.official.enabled".equals(key)&&!Set.of("auto","true","false").contains(value))
            throw new BusinessException(400,"公众号通知开关无效");
        if("withdraw.require_identity_match".equals(key)&&!Set.of("true","false").contains(value))
            throw new BusinessException(400,"提现实名校验开关无效");
        if ("auth.age_confirmation.enabled".equals(key) && !Set.of("true", "false").contains(value))
            throw new BusinessException(400, "年龄确认开关无效");
        if("auth.primary_method".equals(key)&&!Set.of("PHONE","WECHAT").contains(value))
            throw new BusinessException(400,"网页主登录方式只能是 PHONE 或 WECHAT");
        if("identity.prompt_mode".equals(key)&&!Set.of("OFF","REMIND","REQUIRED").contains(value))
            throw new BusinessException(400,"实名提醒方式只能是 OFF、REMIND 或 REQUIRED");
        if("membership.tiers".equals(key)) com.delta.common.membership.MembershipTierRules.parseStrict(value);
        if("marketing.invite.reward_amount".equals(key)) {
            try {
                var amount = new java.math.BigDecimal(value);
                if (amount.signum() <= 0 || amount.compareTo(new java.math.BigDecimal("100000")) > 0 || amount.scale() > 2)
                    throw new IllegalArgumentException();
            } catch (Exception error) {
                throw new BusinessException(400,"邀请奖励金额须为 0.01 至 100000 元，最多两位小数");
            }
        }
        return value;
    }

    private static void validateNotificationAndRiskRules(String key, String value) {
        if(key.startsWith("wechat.official.template.")) NotificationTemplateRules.official(value);
        if(key.startsWith("wechat.official.templates.")) NotificationTemplateRules.officialRoles(value);
        if(key.startsWith("sms.notification.templates.")) NotificationTemplateRules.smsRoles(value);
        if(Set.of("risk.media.endpoint","wechat.official.redirect_url","wechat.official.staff_redirect_url").contains(key)&&!value.isBlank())try{var uri=java.net.URI.create(value);if(!"https".equals(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null||uri.getFragment()!=null)throw new IllegalArgumentException();}catch(Exception e){throw new BusinessException(400,"请填写有效HTTPS地址");}
        if("risk.freeze_threshold".equals(key))try{int n=Integer.parseInt(value);if(n<1||n>100)throw new IllegalArgumentException();}catch(Exception e){throw new BusinessException(400,"违规阈值须为1至100之间整数");}
    }

    private static String normalizeSiteLinks(String key, String value) {
        if("site.tech_support_text".equals(key)) {
            value = value.trim();
            if(value.isEmpty() || value.length()>80) throw new BusinessException(400,"技术支持文字须为1至80个字符");
        }
        if("site.tech_support_url".equals(key)) {
            value = value.trim();
            if(!value.isEmpty()) {
                try {
                    java.net.URI uri = java.net.URI.create(value);
                    if(uri.getHost()==null || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())))
                        throw new IllegalArgumentException();
                } catch(Exception e) {
                    throw new BusinessException(400,"技术支持链接须为有效的 http 或 https 地址");
                }
            }
        }
        if("site.staff_web_url".equals(key) && !value.isBlank()) {
            try {
                java.net.URI uri = java.net.URI.create(value.trim());
                if(!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null
                        || uri.getQuery()!=null || uri.getFragment()!=null
                        || (uri.getPath()!=null && !uri.getPath().isEmpty() && !"/".equals(uri.getPath())))
                    throw new IllegalArgumentException();
                value = uri.getScheme().toLowerCase(java.util.Locale.ROOT) + "://" + uri.getRawAuthority();
            } catch(Exception e) {
                throw new BusinessException(400,"工作人员后台地址须为不含路径的 HTTPS Origin");
            }
        }
        if("site.customer_web_url".equals(key) && !value.isBlank()) {
            try {
                java.net.URI uri = java.net.URI.create(value.trim());
                if(!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null
                        || uri.getQuery()!=null || uri.getFragment()!=null
                        || (uri.getPath()!=null && !uri.getPath().isEmpty() && !"/".equals(uri.getPath())))
                    throw new IllegalArgumentException();
                value = uri.getScheme().toLowerCase(java.util.Locale.ROOT) + "://" + uri.getRawAuthority();
            } catch(Exception e) {
                throw new BusinessException(400,"客户 H5 站点地址须为不含路径的 HTTPS Origin");
            }
        }
        return value;
    }

    private static void validateOperationalRules(String key, String value) {
        if("customer_service.mode".equals(key)) {
            if(!Set.of("internal","external").contains(value)) throw new BusinessException(400,"客服接入方式不正确");
        }
        if("customer_service.home_icon_visible".equals(key)) {
            if(!Set.of("true","false").contains(value)) throw new BusinessException(400,"首页客服图标显示设置不正确");
        }
        if(Set.of("order.purchase_enabled","order.contact_purchase_enabled","order.guest_checkout_enabled","player.directory.enabled",
                "order.cooperation.enabled","auth.phone.enabled","auth.password.enabled","auth.wechat.enabled",
                "identity.auto.enabled","membership.enabled","marketing.coupon.issue_enabled",
                "marketing.coupon.redeem_enabled","marketing.invite.enabled","display.spend_rank.enabled",
                "display.purchase_feed.enabled").contains(key)
                && !Set.of("true","false").contains(value)) {
            throw new BusinessException(400,"功能开关设置不正确");
        }
        if("customer_service.external_url".equals(key) && !value.isBlank()) {
            try {
                java.net.URI uri = java.net.URI.create(value);
                if(!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getUserInfo()!=null || uri.getFragment()!=null)
                    throw new IllegalArgumentException();
            } catch(Exception e) {
                throw new BusinessException(400,"企业微信客服链接须为有效的 HTTPS 地址");
            }
        }
        if("player.deposit_mode".equals(key)) {
            if(!Set.of("REQUIRED","NONE","BEFORE_WITHDRAW").contains(value)) throw new BusinessException(400,"打手押金政策不正确");
        }
        if("risk.media.review_mode".equals(key)) {
            if(!Set.of("AUTO","MANUAL").contains(value)) throw new BusinessException(400,"图片语音审核方式不正确");
        }
        if(Set.of("withdraw.min_amount","player.deposit_amount","sms.aliyun.player_fee").contains(key)) {
            try{var n=new java.math.BigDecimal(value);if(n.signum()<0 || n.stripTrailingZeros().scale()>2 || n.compareTo(new java.math.BigDecimal("1000000"))>0)throw new IllegalArgumentException();}
            catch(Exception e){throw new BusinessException(400,"金额配置无效");}
        }
        if(Set.of("withdraw.max_daily_count","order.auto_confirm_hours",
                "order.pay_deadline_minutes","order.max_active_per_player").contains(key)) {
            try {
                int n = Integer.parseInt(value);
                if (n < 1 || n > 1000) throw new IllegalArgumentException();
            } catch (Exception e) {
                throw new BusinessException(400,"次数与时长须为1至1000之间的整数");
            }
        }
    }
}
