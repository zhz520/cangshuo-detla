package com.delta.system.service.config;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.system.entity.SysConfig;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
final class PaymentConfigDefaults {
    private final SysConfigService sysConfigService;
    private final MissingConfigDefaults defaults;

    void ensure(boolean wxPayEnabledFallback) {
        defaults.ensure("wx.pay.enabled", "启用微信支付", String.valueOf(wxPayEnabledFallback), "boolean", "微信支付配置",
                "关闭后小程序和 H5 均不可发起微信支付，但余额支付不受影响");
        defaults.ensure("wx.pay.miniapp-enabled", "启用小程序支付", "true", "boolean", "微信支付配置",
                "独立开关；开启后所有支付页面均可选择小程序支付");
        defaults.ensure("wx.pay.h5-enabled", "启用 H5 支付", "false", "boolean", "微信支付配置",
                "仅在 H5 站点已实际部署并可访问时开启；未开启时移动端浏览器回退公众号二维码");
        defaults.ensure("wx.pay.official-enabled", "启用微信公众号支付", "false", "boolean", "微信支付配置",
                "独立开关；开启后 H5 支付入口优先使用公众号支付，不按是否微信内置浏览器隐藏");
        defaults.ensure("wx.pay.appid", "小程序支付 AppID", "", "text", "微信支付配置",
                "仅小程序支付使用；须与商户号绑定。公众号支付请填写下方独立公众号 AppID");
        defaults.ensure("wx.pay.official-appid", "公众号支付 AppID", "", "text", "微信支付配置",
                "公众号支付使用；必须是已完成认证、已绑定商户号且配置网页授权域名的公众号 AppID");
        defaults.ensure("wx.pay.official-appsecret", "公众号 AppSecret", "", "text", "微信支付配置",
                "用于 snsapi_base 网页授权换取公众号 OpenID；保存后不回显");
        defaults.ensure("wx.pay.official-return-origin", "公众号支付站点 Origin", "", "text", "微信支付配置",
                "填写 https://客户正式域名，不含路径；授权回调固定为 /api/pay/wx/official/callback");
        defaults.ensure("wx.pay.mch-id", "微信支付商户号", "", "text", "微信支付配置",
                "微信支付商户平台的商户号");
        defaults.ensure("wx.pay.notify-url", "支付回调地址", "", "text", "微信支付配置",
                "例如：https://你的域名/api/pay/wx/notify，必须是微信可访问的 HTTPS 地址");
        defaults.ensure("wx.pay.refund-notify-url", "退款回调地址", "", "text", "微信支付配置",
                "可选；留空时由支付回调地址自动推导为 /api/pay/wx/refund-notify");
        defaults.ensure("wx.pay.api-v3-key", "微信支付 API v3 密钥", "", "text", "微信支付配置",
                "微信商户平台 API 安全中设置的 API v3 密钥");
        defaults.ensure("wx.pay.private-key-path", "商户私钥文件", "", "file", "微信支付配置",
                "上传 apiclient_key.pem 或 .key 文件，保存后立即生效");
        defaults.ensure("wx.pay.cert-serial-no", "商户证书序列号", "", "text", "微信支付配置",
                "微信支付商户证书序列号");
        defaults.ensure("wx.pay.public-key-path", "微信支付公钥文件", "", "file", "微信支付配置",
                "上传微信支付公钥 pub_key.pem，保存后立即生效");
        defaults.ensure("wx.pay.public-key-id", "微信支付公钥 ID", "", "text", "微信支付配置",
                "微信支付平台展示的微信支付公钥 ID");
        defaults.ensure("wx.pay.h5-type", "H5 客户端类型", "WAP", "text", "微信支付配置",
                "填写 WAP、IOS 或 ANDROID；普通手机浏览器使用 WAP");
        defaults.ensure("wx.pay.h5-app-name", "H5 应用名称", "三角洲服务", "text", "微信支付配置",
                "微信 H5 支付场景中的应用名称");
    }

    void refreshLabels() {
        SysConfig wxAppId = sysConfigService.getOne(new LambdaQueryWrapper<SysConfig>()
                .eq(SysConfig::getConfigKey, "wx.pay.appid"));
        if (wxAppId != null && !"小程序支付 AppID".equals(wxAppId.getConfigName())) {
            wxAppId.setConfigName("小程序支付 AppID");
            wxAppId.setRemark("仅小程序支付使用；公众号支付请填写独立的公众号 AppID");
            sysConfigService.updateById(wxAppId);
        }
        for (String[] meta : java.util.List.of(
                new String[]{"wx.pay.miniapp-enabled", "启用小程序支付", "独立开关；开启后所有支付页面均可选择小程序支付"},
                new String[]{"wx.pay.h5-enabled", "启用 H5 支付", "独立开关；开启后所有 H5 支付页面均可选择 H5 支付，不再按浏览器类型自动隐藏"},
                new String[]{"wx.pay.official-enabled", "启用微信公众号支付", "独立开关；开启后 H5 支付入口优先使用公众号支付，不按是否微信内置浏览器隐藏"})) {
            SysConfig toggle = sysConfigService.getOne(new LambdaQueryWrapper<SysConfig>()
                    .eq(SysConfig::getConfigKey, meta[0]));
            if (toggle != null && (!meta[1].equals(toggle.getConfigName()) || !meta[2].equals(toggle.getRemark()))) {
                toggle.setConfigName(meta[1]);
                toggle.setRemark(meta[2]);
                sysConfigService.updateById(toggle);
            }
        }
    }
}
