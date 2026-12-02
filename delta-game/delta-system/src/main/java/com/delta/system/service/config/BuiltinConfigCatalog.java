package com.delta.system.service.config;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.common.utils.ProductDetailMedia;
import com.delta.system.entity.SysConfig;
import com.delta.system.service.SysConfigService;

import java.time.LocalDateTime;

/** Initializes settings on administrative reads only; the public projection must never call this. */
public final class BuiltinConfigCatalog {
    private final SysConfigService sysConfigService;
    private final MissingConfigDefaults defaults;
    private final PaymentConfigDefaults payments;

    public BuiltinConfigCatalog(SysConfigService sysConfigService) {
        this.sysConfigService = sysConfigService;
        this.defaults = new MissingConfigDefaults(sysConfigService);
        this.payments = new PaymentConfigDefaults(sysConfigService, defaults);
    }

    public void ensure(boolean wxPayEnabledFallback) {
        ensureDeliveryAndRisk();
        ensureSiteAndLogin();
        defaults.ensure(ProductDetailMedia.SITE_KEY, "商品详情图展示", ProductDetailMedia.DEFAULT,
                "detail-media", "前台展示", "");
        defaults.ensure(ProductDetailMedia.CARD_SITE_KEY, "首页/商品卡片预览图默认适应模式", ProductDetailMedia.DEFAULT,
                "detail-media", "前台展示", "");
        payments.ensure(wxPayEnabledFallback);
        ensureSms();
        payments.refreshLabels();
    }

    private void ensureDeliveryAndRisk() {
        defaults.ensure("email.notifications.enabled","启用邮件通知","false","boolean","邮件通知","邮件通知总开关，仅由邮件通知专用页面维护");
        defaults.ensure("email.notifications.host","SMTP 服务器","","text","邮件通知","客户自有 SMTP 服务器地址");
        defaults.ensure("email.notifications.port","SMTP 端口","465","number","邮件通知","通常 TLS 使用 465，STARTTLS 使用 587");
        defaults.ensure("email.notifications.security","SMTP 加密方式","TLS","text","邮件通知","TLS 或 STARTTLS");
        defaults.ensure("email.notifications.username","SMTP 邮箱账号","","text","邮件通知","用于 SMTP 身份认证的邮箱账号");
        defaults.ensure("email.notifications.password","SMTP 密码","","text","邮件通知","保存后不回显，仅使用邮件通知专用接口维护");
        defaults.ensure("email.notifications.from_address","发件邮箱","","text","邮件通知","运营通知的 From 地址");
        defaults.ensure("email.notifications.sender_name","发件人名称","运营通知","text","邮件通知","收件人看到的发件人名称");
        defaults.ensure("email.notifications.recipients","运营收件邮箱","[]","json","邮件通知","最多 20 个邮箱，自动去重");
        defaults.ensure("email.notifications.events","邮件通知事件","[]","json","邮件通知","只排队已勾选的事件，由专用页面维护");
        defaults.ensure("settlement.cs_rate","客服提成占俱乐部抽成比例","0","text","结算配置","0至1，按下单时快照计算；如0.2表示俱乐部抽成的20%计入客服提成台账");
        defaults.ensure("settlement.hold_hours","订单收益售后观察期","72","number","结算配置","订单确认后先进入待结算收益，观察期结束且无投诉、退款时转为可提现余额；单位小时，0至720");
        defaults.ensure("player.invite_required","仅允许邀请入驻","false","boolean","入驻配置","开启后入驻必须使用有效邀请链接");
        defaults.ensure("risk.freeze_threshold","违规冻结阈值","3","text","内容风控","系统拦截或人工明确标记的违规累计达到此次数后冻结接单");
        defaults.ensure("risk.media.review_mode","图片语音审核方式","AUTO","text","内容风控","AUTO：优先自动检测，未配置或不可用时转人工；MANUAL：不调用自动检测，直接进入人工审核");
        defaults.ensure("risk.media.endpoint","图片语音系统检测接口","","text","内容风控","HTTPS检测网关，执行图片OCR与语音转写风控，返回verdict: SAFE或BLOCK；未配置或不可用时转人工审核");
        defaults.ensure("risk.media.token","检测接口令牌","","text","内容风控","仅发送到已配置的HTTPS检测接口，保存后不回显");
        defaults.ensure("wechat.official.enabled","公众号模板通知","auto","select","公众号通知","自动模式仅启用托管发送账号，不影响直连账号");
        defaults.ensure("wechat.official.app_id","公众号AppID","","text","公众号通知","填写具备模板消息权限的公众号AppID");
        defaults.ensure("wechat.official.app_secret","公众号AppSecret","","text","公众号通知","保存后不回显");
        defaults.ensure("wechat.official.redirect_url","客户与打手绑定回调页","","text","公众号通知","客户 H5 的HTTPS地址，例如 https://shop.example.com/# 前的主页面地址；授权后会回到客户 H5 并继续完成客户或打手绑定");
        syncConfigMetadata("wechat.official.redirect_url","客户与打手绑定回调页","客户 H5 的HTTPS地址，例如 https://shop.example.com/# 前的主页面地址；授权后会回到客户 H5 并继续完成客户或打手绑定");
        defaults.ensure("wechat.official.staff_redirect_url","管理员与客服绑定回调页","","text","公众号通知","工作人员后台的HTTPS绑定页，例如 https://staff.example.com/h5/wechat-binding；旧 /mobile/wechat-binding 配置会自动改写；不含#和查询参数，并在微信后台配置该后台域名为网页授权域名");
        syncConfigMetadata("wechat.official.staff_redirect_url","管理员与客服绑定回调页","工作人员后台的HTTPS绑定页，例如 https://staff.example.com/h5/wechat-binding；旧 /mobile/wechat-binding 配置会自动改写；不含#和查询参数，并在微信后台配置该后台域名为网页授权域名");
        migrateLegacyStaffRedirect();
        defaults.ensure("wechat.official.templates.user","客户专属模板组","{}","json","公众号通知","按事件直接填写微信模板ID和参数；支持当前官方thing/character_string/time/amount等字段类型");
        defaults.ensure("wechat.official.templates.player","打手专属模板组","{}","json","公众号通知","按事件直接填写微信模板ID和参数；支持当前官方thing/character_string/time/amount等字段类型");
        defaults.ensure("wechat.official.templates.admin","管理员专属模板组","{}","json","公众号通知","按事件直接填写微信模板ID和参数；支持当前官方thing/character_string/time/amount等字段类型");
        defaults.ensure("wechat.official.templates.cs","客服专属模板组","{}","json","公众号通知","按事件直接填写微信模板ID和参数；支持当前官方thing/character_string/time/amount等字段类型");
        for(String event:java.util.List.of("new_order","order_accepted","order_completed","material_reviewed","withdraw_reviewed"))defaults.ensure("wechat.official.template."+event,"模板映射："+event,"{}","json","公众号通知","JSON：templateId及fields；系统数据源可在公众号通知配置页按分类查看，字段名需与微信模板一致");
    }

    private void ensureSiteAndLogin() {
        for (var banner : BannerSetting.values()) banner.ensure(defaults);
        defaults.ensure(SiteFont.KEY, "全站字体", SiteFont.DEFAULT, "select", "站点配置", "");
        defaults.ensure("site.tech_support_text", "技术支持文字", "KK云网络提供技术支持", "text", "站点配置",
                "显示在用户、打手和客服“我的”页面底部，最多80个字符");
        defaults.ensure("site.tech_support_url", "技术支持链接", "", "text", "站点配置",
                "可填写 http:// 或 https:// 开头的链接；留空时底部文字不可点击");
        defaults.ensure("site.staff_web_url", "工作人员后台地址", "", "text", "站点配置",
                "管理员与客服使用的 HTTPS 后台 Origin，例如 https://jgsapi.example.com；客户H5旧工作人员入口会跳转到这里");
        defaults.ensure("site.customer_web_url", "客户 H5 站点地址", "", "text", "站点配置",
                "微信网页登录完成后的客户 H5 HTTPS Origin，例如 https://shop.example.com；不含路径、查询参数和片段");
        defaults.ensure("customer_service.mode", "客服接入方式", "internal", "text", "客服配置",
                "internal：使用系统内置客服；external：跳转第三方企业微信客服链接");
        defaults.ensure("customer_service.external_url", "第三方企业微信客服链接", "", "text", "客服配置",
                "选择 external 时填写企业微信客服的 HTTPS 链接；未填写时仍使用内置客服");
        defaults.ensure("customer_service.home_icon_visible", "首页客服悬浮图标", "true", "boolean", "客服配置",
                "关闭后首页不显示悬浮客服图标；商品详情页和“我的”页面客服入口不受影响");
        defaults.ensure("notice.popup_every_visit", "首页公告每次刷新都弹窗", "true", "boolean", "公告配置",
                "开启后浏览器刷新会展示已发布的首页公告，切换页面不会重复弹出；关闭后仅在新版本公告首次出现时提醒");
        defaults.ensure("order.purchase_enabled", "启用前台购买", "true", "boolean", "订单配置",
                "关闭后前台隐藏全部立即购买和立即点单按钮，并禁止创建新订单；已有订单仍可支付和处理");
        defaults.ensure("order.contact_purchase_enabled", "暂停购买时仅联系客服", "false", "boolean", "订单配置",
                "关闭前台购买后，商品详情显示“联系客服购买”并直达客服；关闭此开关时显示“购买已暂停”。前端购买开关开启时此配置不生效");
        defaults.ensure("order.guest_checkout_enabled", "允许游客下单", "false", "boolean", "订单配置",
                "开启后未登录用户可用手机号和查单码创建游客订单；游客订单使用独立影子账户，不写入正式会员统计");
        defaults.ensure("order.cooperation.enabled", "启用协同打单", "true", "boolean", "订单配置",
                "关闭后不再接受新的队友邀请；已经确认的队伍仍可继续履约、退款和结算");
        defaults.ensure("auth.age_confirmation.enabled","打开前台前确认已满18岁","false","boolean","账号与登录","");
        defaults.ensure("auth.phone.enabled", "启用手机验证码登录", "true", "boolean", "账号与登录",
                "关闭后网页端不再提供手机验证码登录；密码辅助入口和微信登录分别受独立开关控制");
        defaults.ensure("auth.password.enabled", "启用密码辅助登录", "true", "boolean", "账号与登录",
                "关闭后网页端不显示密码登录入口；已设置密码的账号仍可通过其他已启用方式登录");
        defaults.ensure("auth.wechat.enabled", "启用网页微信登录", "false", "boolean", "账号与登录",
                "开启后还需配置公众号 AppID 和 AppSecret；仅影响网页登录，不改变公众号通知绑定");
        defaults.ensure("auth.primary_method", "网页主登录方式", "PHONE", "text", "账号与登录",
                "可选 PHONE 或 WECHAT；微信未完成配置时客户端自动回退可用登录方式");
        for(String[] item:java.util.List.of(
                new String[]{"identity.auto.enabled","启用自动二要素实名","false","boolean","实名配置","开启后仍受授权中心服务余额和实名策略约束"},
                new String[]{"identity.prompt_mode","实名提醒方式","OFF","text","实名配置","OFF/REMIND/REQUIRED；REQUIRED 只限制配置指定的业务动作"},
                new String[]{"membership.enabled","启用用户会员等级","false","boolean","会员配置","关闭后停止新增会员权益，既有等级和历史记录保留"},
                new String[]{"membership.tiers","会员等级规则",com.delta.common.membership.MembershipTierRules.DEFAULT_TIERS_JSON,"json","会员配置","按有效净消费成长；minSpend 单位元，discountRate 为0到1之间的折扣率"},
                new String[]{"marketing.coupon.issue_enabled","启用优惠券发放","false","boolean","营销配置","关闭后停止领券和新发券，已发有效券按原规则处理"},
                new String[]{"marketing.coupon.redeem_enabled","启用优惠券核销","true","boolean","营销配置","紧急停用开关；关闭后新订单不能使用优惠券"},
                new String[]{"marketing.invite.enabled","启用邀请奖励","false","boolean","营销配置","停止新邀请归因和新奖励，已满足资格的奖励继续履约"},
                new String[]{"marketing.invite.reward_amount","邀请首单奖励金额","10","number","营销配置","被邀请人首个合格订单确认后记录的奖励金额，单位元"},
                new String[]{"display.spend_rank.enabled","启用消费排行","false","boolean","展示配置","关闭后隐藏榜单及公开接口，基础财务数据保留"},
                new String[]{"display.purchase_feed.enabled","首页真实购买弹幕","false","boolean","展示配置","开启后在首页展示已同意用户的真实购买弹幕，关闭不影响订单和支付处理"}))
            defaults.ensure(item[0],item[1],item[2],item[3],item[4],item[5]);
        defaults.ensure("player.directory.enabled", "展示打手页面", "true", "boolean", "打手配置",
                "关闭后隐藏用户端底部打手入口，并阻止直接打开打手列表或详情页面");
        defaults.ensure("sms.aliyun.otp_enabled","启用短信验证码登录","false","boolean","短信配置","仅在验证码模板和短信风控验收后开启");
        defaults.ensure("player.deposit_mode", "打手押金政策",
                "true".equalsIgnoreCase(sysConfigService.getConfigValue("player.deposit_required","true"))?"REQUIRED":"NONE",
                "text", "打手配置", "REQUIRED：入驻必须缴纳；NONE：全部不收；BEFORE_WITHDRAW：入驻免交，提现前按等级补交");
        defaults.ensure("player.deposit_amount", "打手入驻押金金额", "100", "number", "打手配置",
                "开启打手押金时的应支付金额，单位：元");
        defaults.ensure("withdraw.require_identity_match", "提现校验收款人实名", "true", "boolean", "提现配置",
                "开启后收款账户姓名必须与已通过实名或入驻真实姓名一致，避免换绑他人账户收款");
        defaults.ensure("wallet.recharge.packages", "余额充值套餐",
                "[{\"id\":\"100\",\"name\":\"基础套餐\",\"amount\":100,\"bonus\":10,\"enabled\":true,\"sort\":1},{\"id\":\"300\",\"name\":\"进阶套餐\",\"amount\":300,\"bonus\":40,\"enabled\":true,\"sort\":2},{\"id\":\"500\",\"name\":\"畅玩套餐\",\"amount\":500,\"bonus\":100,\"enabled\":true,\"sort\":3}]",
                "json", "余额配置", "配置用户充值金额及赠送余额，单位：元");
    }

    private void ensureSms() {
        defaults.ensure("chat.sms_remind.enabled", "启用聊天短信提醒", "true", "boolean", "短信配置",
                "控制会话内的短信提醒，不影响登录验证码及其他短信通知");
        defaults.ensure("sms.aliyun.cooldown_seconds", "客服短信提醒冷却秒数", "60", "number", "短信配置",
                "客服发送短信提醒的冷却时间");
        defaults.ensure("sms.aliyun.user_player_cooldown_seconds", "用户/打手短信冷却秒数", "600", "number", "短信配置",
                "用户端和打手端全局发送短信提醒冷却时间");
        defaults.ensure("sms.aliyun.player_fee", "打手短信提醒扣费金额", "0.05", "number", "短信配置",
                "打手每次成功发送短信提醒时从余额中扣除的金额");
        defaults.ensure("sms.gateway.enabled", "启用授权中心短信网关", "false", "boolean", "短信配置",
                "开启后短信统一经授权中心发送和计费；授权中心未配置模板或额度不足时发送失败关闭");
        defaults.ensure("sms.gateway.timeout-ms", "短信网关超时毫秒", "8000", "number", "短信配置",
                "建议 5000 至 15000；超时只返回未知状态，客户端不能自动换幂等键重发");
        defaults.ensure("sms.gateway.client-version", "短信网关客户端版本", "1.16.5", "text", "短信配置",
                "用于授权中心模板最低版本校验，不要写客户展示版本");

    }

    /** 一次性修正旧版工作人员公众号回调路径，避免 /mobile 下线后绑定失败。 */
    private void migrateLegacyStaffRedirect() {
        SysConfig config = sysConfigService.getOne(new LambdaQueryWrapper<SysConfig>()
                .eq(SysConfig::getConfigKey, "wechat.official.staff_redirect_url"));
        if (config == null || config.getConfigValue() == null
                || !config.getConfigValue().contains("/mobile/wechat-binding")) return;
        String migrated = sysConfigService.currentWebUrls().checked(InstanceWebUrls.STAFF_CALLBACK, config.getConfigValue());
        if (migrated == null || migrated.equals(config.getConfigValue())) return;
        SysConfig update = new SysConfig();
        update.setId(config.getId());
        update.setConfigValue(migrated);
        update.setUpdatedAt(LocalDateTime.now());
        sysConfigService.updateById(update);
    }

    private void syncConfigMetadata(String key, String name, String remark) {
        SysConfig config = sysConfigService.getOne(new LambdaQueryWrapper<SysConfig>().eq(SysConfig::getConfigKey, key));
        if (config == null || (name.equals(config.getConfigName()) && remark.equals(config.getRemark()))) return;
        SysConfig update = new SysConfig();
        update.setId(config.getId());
        update.setConfigName(name);
        update.setRemark(remark);
        sysConfigService.updateById(update);
    }
}
