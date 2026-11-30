-- Install missing public defaults only. Existing grants, settings and customer rows are never updated.

SET NAMES utf8mb4;

INSERT INTO staff_role(code,name,permissions,builtin)
SELECT 'ADMIN','管理员','["*","order.refund"]',1 WHERE NOT EXISTS (SELECT 1 FROM staff_role WHERE code='ADMIN');
INSERT INTO staff_role(code,name,permissions,builtin)
SELECT 'CS','客服','["order.read","order.manage","player.manage","media.review","chat.manage","user.read"]',1 WHERE NOT EXISTS (SELECT 1 FROM staff_role WHERE code='CS');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'order.purchase_enabled','启用前台购买','true','boolean','订单配置','关闭后前台隐藏全部立即购买和立即点单按钮，并禁止创建新订单；已有订单仍可支付和处理' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='order.purchase_enabled');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'order.contact_purchase_enabled','暂停购买时仅联系客服','false','boolean','订单配置','关闭前台购买后，商品详情显示“联系客服购买”并直达客服；关闭此开关时显示“购买已暂停”。前端购买开关开启时此配置不生效' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='order.contact_purchase_enabled');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'order.guest_checkout_enabled','允许游客下单','false','boolean','订单配置','开启后未登录用户可用手机号和查单码创建游客订单；游客订单使用独立影子账户，不写入正式会员统计' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='order.guest_checkout_enabled');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'order.cooperation.enabled','启用协同打单','true','boolean','订单配置','关闭后不再接受新的队友邀请；已经确认的队伍仍可继续履约、退款和结算' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='order.cooperation.enabled');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'auth.phone.enabled','启用手机验证码登录','true','boolean','订单配置','关闭后网页端不再提供手机验证码登录；密码辅助入口和微信登录分别受独立开关控制' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='auth.phone.enabled');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'auth.password.enabled','启用密码辅助登录','true','boolean','订单配置','关闭后网页端不显示密码登录入口；已设置密码的账号仍可通过其他已启用方式登录' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='auth.password.enabled');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'auth.wechat.enabled','启用网页微信登录','false','boolean','订单配置','开启后还需配置公众号 AppID 和 AppSecret；仅影响网页登录，不改变公众号通知绑定' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='auth.wechat.enabled');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'player.directory.enabled','展示打手页面','true','boolean','订单配置','关闭后隐藏用户端底部打手入口，并阻止直接打开打手列表或详情页面' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='player.directory.enabled');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'features.reward_grab','打赏与抢单验证规则','{"rewardEnabled":false,"minAmount":1,"maxAmount":200,"validDays":30,"userDailyLimit":10,"playerDailyLimit":5,"pairDailyLimit":5,"feePercent":0,"captchaSeconds":120,"captchaAttempts":5,"captchaRefreshSeconds":10}','json','reward-grab','在打赏与抢单设置页面修改' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='features.reward_grab');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'auth.age_confirmation.enabled','打开前台前确认已满18岁','false','boolean','账号与登录','' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='auth.age_confirmation.enabled');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'auth.primary_method','网页主登录方式','PHONE','text','账号与登录','可选 PHONE 或 WECHAT；微信未完成配置时客户端自动回退可用登录方式' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='auth.primary_method');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'site.customer_web_url','客户 H5 站点地址','','text','站点配置','微信网页登录完成后的客户 H5 HTTPS Origin，不含路径、查询参数和片段' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='site.customer_web_url');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'settlement.hold_hours','订单收益售后观察期','72','number','结算配置','订单确认后先进入待结算收益，观察期结束且无投诉、退款时转为可提现余额；单位小时，0至720' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='settlement.hold_hours');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'withdraw.require_identity_match','提现校验收款人实名','true','boolean','提现配置','开启后收款账户姓名必须与已通过实名或入驻真实姓名一致，避免换绑他人账户收款' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='withdraw.require_identity_match');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'identity.auto.enabled','启用自动二要素实名','false','boolean','实名配置','开启后仍受授权中心服务余额和实名策略约束' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='identity.auto.enabled');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'identity.prompt_mode','实名提醒方式','OFF','text','实名配置','OFF/REMIND/REQUIRED；REQUIRED 只限制配置指定的业务动作' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='identity.prompt_mode');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'membership.enabled','启用用户会员等级','false','boolean','会员配置','关闭后停止新增会员权益，既有等级和历史记录保留' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='membership.enabled');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'membership.tiers','会员等级规则','[{"code":"NORMAL","name":"普通会员","minSpend":0,"discountRate":1},{"code":"SILVER","name":"白银会员","minSpend":500,"discountRate":0.98},{"code":"GOLD","name":"黄金会员","minSpend":2000,"discountRate":0.95}]','json','会员配置','按有效净消费成长；minSpend 单位元，discountRate 为0到1之间的折扣率' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='membership.tiers');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'marketing.coupon.issue_enabled','启用优惠券发放','false','boolean','营销配置','关闭后停止领券和新发券，已发有效券按原规则处理' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='marketing.coupon.issue_enabled');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'marketing.coupon.redeem_enabled','启用优惠券核销','true','boolean','营销配置','紧急停用开关；关闭后新订单不能使用优惠券' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='marketing.coupon.redeem_enabled');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'marketing.invite.enabled','启用邀请奖励','false','boolean','营销配置','停止新邀请归因和新奖励，已满足资格的奖励继续履约' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='marketing.invite.enabled');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'marketing.invite.reward_amount','邀请首单奖励金额','10','number','营销配置','被邀请人首个合格订单确认后记录的奖励金额，单位元' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='marketing.invite.reward_amount');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'display.spend_rank.enabled','启用消费排行','false','boolean','展示配置','关闭后隐藏榜单及公开接口，基础财务数据保留' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='display.spend_rank.enabled');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'display.purchase_feed.enabled','启用最近购买动态','false','boolean','展示配置','关闭后停止公开展示，不停止订单和支付处理' WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='display.purchase_feed.enabled');

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'player.deposit_mode','打手押金政策',
       IF((SELECT config_value FROM sys_config WHERE config_key='player.deposit_required' LIMIT 1)='false','NONE','REQUIRED'),
       'text','打手配置','REQUIRED：入驻必须缴纳；NONE：全部不收；BEFORE_WITHDRAW：入驻免交，提现前按等级补交'
WHERE NOT EXISTS(SELECT 1 FROM sys_config WHERE config_key='player.deposit_mode');

INSERT INTO `sys_config` (`config_key`, `config_name`, `config_value`, `value_type`, `config_group`, `remark`, `created_at`, `updated_at`)
SELECT 'player.deposit_amount', '打手入驻押金金额', '100', 'number', '打手配置', '开启打手押金时的应支付金额，单位：元', NOW(), NOW()
WHERE NOT EXISTS (
    SELECT 1 FROM `sys_config` WHERE `config_key` = 'player.deposit_amount'
);
