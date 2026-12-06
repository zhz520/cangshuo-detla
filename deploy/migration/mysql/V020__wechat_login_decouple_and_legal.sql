-- V020: 微信登录与公众号通知彻底解耦 + 完整用户协议与隐私政策升级
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS `wechat_login_identity` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '登录身份ID',
  `app_id` VARCHAR(64) COLLATE utf8mb4_0900_bin NOT NULL COMMENT '微信应用AppID（服务号或开放平台网站应用）',
  `user_id` BIGINT NOT NULL COMMENT '用户ID',
  `openid` VARCHAR(128) COLLATE utf8mb4_0900_bin NOT NULL COMMENT '该应用下的OpenID',
  `legacy_phone_guard` CHAR(64) CHARACTER SET ascii NULL COMMENT '旧共用绑定必须先验证迁移时的原手机号；核验后清空',
  `unionid` VARCHAR(128) COLLATE utf8mb4_0900_bin NULL COMMENT '微信开放平台UnionID',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY `uk_wechat_login_app_openid` (app_id, openid),
  UNIQUE KEY `uk_wechat_login_app_user` (app_id, user_id),
  KEY `idx_wechat_login_user` (user_id),
  KEY `idx_wechat_login_unionid` (unionid)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE IF NOT EXISTS `user_profile_review` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '审核记录ID',
  `user_id` BIGINT NOT NULL COMMENT '用户ID',
  `current_nickname` VARCHAR(64) NULL COMMENT '提交时原昵称',
  `current_avatar` VARCHAR(500) NULL COMMENT '提交时原头像',
  `requested_nickname` VARCHAR(64) NULL COMMENT '申请修改的新昵称',
  `requested_avatar` VARCHAR(500) NULL COMMENT '申请修改的新头像',
  `status` VARCHAR(20) NOT NULL DEFAULT 'PENDING' COMMENT '审核状态：PENDING/APPROVED/REJECTED/CANCELLED',
  `reviewer_id` BIGINT NULL COMMENT '审核人ID（管理员或客服）',
  `reviewer_role` VARCHAR(20) NULL COMMENT '审核人角色：ADMIN/CS',
  `review_note` VARCHAR(255) NULL COMMENT '审核备注或驳回原因',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `reviewed_at` DATETIME NULL COMMENT '审核时间',
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY `idx_user_profile_review_status_created` (status, created_at),
  KEY `idx_user_profile_review_user_status` (user_id, status, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE IF NOT EXISTS `wechat_role_notice_recipient` (
  `app_id` VARCHAR(64) COLLATE utf8mb4_0900_bin NOT NULL,
  `user_type` VARCHAR(16) NOT NULL,
  `user_id` BIGINT NOT NULL,
  `openid` VARCHAR(128) COLLATE utf8mb4_0900_bin NOT NULL,
  PRIMARY KEY (app_id, user_type, user_id),
  UNIQUE KEY `uk_wechat_role_recipient_openid` (app_id, user_type, openid)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

-- V020: reviewed additive login/notice backfill and complete legal documents
START TRANSACTION;
SET @delta_v020_done = COALESCE((SELECT NULLIF(TRIM(config_value), '') FROM sys_config WHERE config_key='migration.v020.wechat_backfilled' LIMIT 1), '');

SET @delta_v020_login_app = COALESCE((SELECT NULLIF(TRIM(config_value), '') FROM sys_config WHERE config_key='wechat.official.app_id' LIMIT 1), '');
INSERT INTO wechat_login_identity(app_id, user_id, openid, legacy_phone_guard)
SELECT @delta_v020_login_app, b.user_id, b.openid,
  CASE WHEN u.phone REGEXP '^1[0-9]{10}$' THEN SHA2(CONCAT(b.user_id, ':', b.openid, ':', u.phone), 256) ELSE 'BLOCKED' END
FROM wechat_official_binding b LEFT JOIN `user` u ON u.id=b.user_id
WHERE @delta_v020_done <> '1' AND b.user_type = 'USER' AND @delta_v020_login_app <> '' AND b.openid <> '';

SET @delta_sender_mode = COALESCE((SELECT mode FROM wechat_notice_sender WHERE id=1),'AUTO');
SET @delta_open_count = (SELECT COUNT(*) FROM wechat_mp_account WHERE enabled=1 AND account_mode='OPEN_PLATFORM');
SET @delta_direct = (SELECT app_id FROM wechat_mp_account WHERE enabled=1 AND account_mode='DIRECT'
  AND COALESCE(app_secret_encrypted,'')<>'' ORDER BY is_default DESC,created_at,id LIMIT 1);
SET @delta_v020_notice_app = CASE
  WHEN @delta_sender_mode='MANUAL' THEN (SELECT a.app_id FROM wechat_notice_sender s JOIN wechat_mp_account a ON CAST(a.id AS BINARY)=CAST(s.account_id AS BINARY)
    WHERE s.id=1 AND a.enabled=1 AND a.account_mode='DIRECT' AND COALESCE(a.app_secret_encrypted,'')<>'')
  WHEN @delta_sender_mode='AUTO' AND @delta_open_count<>1 AND @delta_direct IS NOT NULL THEN @delta_direct
  WHEN @delta_sender_mode='AUTO' AND @delta_open_count=0 AND @delta_direct IS NULL
    AND EXISTS(SELECT 1 FROM sys_config WHERE config_key='wechat.official.app_secret' AND TRIM(config_value)<>'')
    AND NOT EXISTS(SELECT 1 FROM wechat_mp_account WHERE CAST(app_id AS BINARY)=CAST(@delta_v020_login_app AS BINARY) AND enabled=0)
    THEN NULLIF(@delta_v020_login_app,'')
  ELSE NULL END;
-- For the active DIRECT/LEGACY app, 1.50 reads only official bindings. An old
-- managed row for the same app is not current consent. Leave it in its legacy
-- table, never promote it over the active role recipient or revive a prior opt-out.
INSERT INTO wechat_role_notice_recipient(app_id, user_type, user_id, openid)
SELECT app_id, user_type, user_id, openid FROM wechat_notice_recipient
WHERE @delta_v020_done <> '1' AND (@delta_v020_notice_app IS NULL OR CAST(app_id AS BINARY) <> CAST(@delta_v020_notice_app AS BINARY));

INSERT INTO wechat_role_notice_recipient(app_id, user_type, user_id, openid)
SELECT @delta_v020_notice_app,b.user_type,b.user_id,b.openid FROM wechat_official_binding b
WHERE @delta_v020_done <> '1' AND @delta_v020_notice_app IS NOT NULL AND b.openid<>'';

INSERT INTO sys_config(config_key, config_name, config_value, value_type, config_group, remark)
SELECT 'migration.v020.wechat_backfilled', 'V020微信身份回填标记', '1', 'STRING', 'system', '一次性回填完成标记，防止重跑V020复活已解绑记录'
WHERE @delta_v020_done <> '1'
ON DUPLICATE KEY UPDATE config_value='1';
COMMIT;

SET @delta_v020_legal_blank = REPLACE('~p{White_Space}+|&(?:nbsp|#0*160|#x0*a0);|</?(?:p|div|span|strong|b|em|i|u|s|strike|h[1-4]|blockquote)~p{White_Space}*>|<br~p{White_Space}*/?>', '~', CHAR(92 USING utf8mb4));

SET @delta_v020_user_agreement = '<h2>一、协议适用与服务说明</h2><p>欢迎使用本电竞陪玩与游戏辅助服务平台（以下简称本平台）。您在注册、登录、浏览、下单、充值、打赏或使用在线沟通等功能前，请务必充分阅读并理解本协议全部条款。您勾选同意或实际使用本平台服务，即视为已完整接受本协议约束。本平台为用户提供游戏陪玩、组队上分、技术指导等服务的信息展示、下单撮合、履约保障、资金结算与售后支持，实际运营主体信息及联系方式以本平台公示资料为准。</p><h2>二、账号注册、登录与使用安全</h2><p>您可通过本平台支持的手机号验证码、账号密码、微信一键登录或电脑及外部浏览器微信扫码登录方式注册和使用账号。微信登录身份与公众号消息通知相互独立，您可随时在账号安全页或通知设置页分别管理与解绑。您应确保提供的注册、实名及收款信息真实、准确、完整，并妥善保管登录凭据。账号仅限本人使用，禁止以任何形式出租、出借、转让或倒卖。未满十八周岁的未成年人不得注册成为平台服务打手，亦不得在未经法定监护人同意的情况下进行消费充值或打赏。</p><h2>三、下单、支付、余额与自愿打赏规则</h2><p>下单前请仔细核对商品说明、所选规格、附加服务、预计时长、注意事项及结算页显示的应付金额。订单支持余额支付或结算页展示的第三方支付渠道。充值余额及赠金仅用于本平台内消费，不计息、不跨账号转移。订单完成后，您可在有效期内自愿向服务打手发起余额或微信打赏；如打赏涉及异常重复支付或管理员依规撤回，平台将按原支付渠道办理退回，且不影响原服务订单状态。请务必通过本平台正规结算通道交易，切勿轻信任何引导私下转账或脱离平台交易的行为，因私下交易产生的损失由行为人自行承担。</p><h2>四、服务履约、取消、退款与售后争议</h2><p>接单与服务过程中，买卖双方应遵守约定时间与游戏规则。服务开始前或因打手爽约、服务不达标等情形需要取消订单、申请更换打手或发起退款的，请通过订单详情页的取消、退款或投诉入口提交申请，并保留订单记录、对局截图与站内沟通记录以便核查。平台客服及管理员将依据客观凭证公正处理售后争议；对处理结果仍有异议的，双方可继续协商，亦可依法向消费者组织投诉、申请调解或通过其他法定途径维权。本协议任何条款均不限制消费者依法享有的合法权益。</p><h2>五、行为规范与站内沟通合规</h2><p>使用本平台及站内聊天功能时，您必须严格遵守中华人民共和国法律法规与社会公序良俗，严禁发布、传播或从事以下违法违规行为：涉黄低俗与色情交易、赌博及博彩引流、电信网络诈骗与冒充客服索要验证码或密码、兜售外挂黑产或盗号违禁品、洗钱跑分与非法换汇、暴力威胁敲诈勒索、诱导私下转账导流、侵害未成年人权益及其他违法违规或扰乱平台秩序的行为。一经发现，本平台有权立即采取屏蔽信息、限制聊天、冻结余额或封禁账号等处置措施，并保留依法向有关主管部门报告与配合调查的权利。</p><h2>六、打手入驻与履约特别约定</h2><p>申请成为服务打手的用户须年满十八周岁并按平台要求完成实名核验、资料审核及押金或接单规则确认。打手应严格按订单约定提供真实、健康、合规的电竞陪伴与指导服务，严禁开挂代打、消极怠工、恶意辱骂、泄露客户隐私或诱导客户脱离平台私下结算。提现结算须遵循平台公示的观察期、抽成比例及收款账户实名一致规则；如发生违规违约或客诉定责，平台有权依据规则扣除相应保证金或未结算收益以弥补受损方。</p><h2>七、知识产权、免责声明与协议变更</h2><p>本平台的界面设计、程序代码、图标商标及原创文案等知识产权归本平台或相关权利人所有，未经书面许可不得擅自复制、抓取或用于商业用途。因不可抗力、基础电信运营商故障、游戏官方服务器维护或第三方支付通道异常导致的服务中断，本平台将尽力协助恢复并在合理范围内减损。本平台可根据业务发展或法律法规变化修订本协议并在显著位置公示；若您不同意修订内容，可停止使用本平台并依法申请注销账号。</p>';
UPDATE content_config
SET config_value = @delta_v020_user_agreement, remark = '用户协议'
WHERE config_key = 'user_agreement'
  AND CAST(config_key AS BINARY) = CAST('user_agreement' AS BINARY)
  AND (
    config_value IS NULL
    OR CAST(config_value AS BINARY) = CAST('<h2>服务与运营者</h2><p>本页为通用说明，尚未列出本站完整的经营信息和服务条款。站点的实际运营者、联系方式，以及由其他经营者提供服务时的相关信息，请查阅本站公开的经营资料。</p><h2>下单与履约</h2><p>本站提供电竞服务浏览和下单入口。下单前请核对商品说明、所选规格、服务内容和结算页显示的应付金额。支付方式以结算时可用的渠道为准；订单详情可用于查看订单状态和服务进度。</p><h2>售后与争议</h2><p>需要取消、退款或反馈服务问题时，可查看订单详情中的相应入口，或通过本站公布的客服渠道联系运营者。请保留订单和沟通记录。可先与经营者协商，也可依法投诉、申请调解或通过其他法定途径解决争议。本说明不限制消费者依法享有的权利。</p>' AS BINARY)
    OR (OCTET_LENGTH(config_value) <= 16384 AND OCTET_LENGTH(REGEXP_REPLACE(LOWER(config_value), @delta_v020_legal_blank COLLATE utf8mb4_general_ci, '', 1, 0, 'c')) = 0)
  );
INSERT INTO content_config(config_key, config_value, remark)
SELECT 'user_agreement', @delta_v020_user_agreement, '用户协议'
WHERE NOT EXISTS (SELECT 1 FROM content_config WHERE config_key = 'user_agreement');

SET @delta_v020_privacy_policy = '<h2>一、总则与个人信息处理原则</h2><p>本平台高度重视用户个人信息与隐私保护，严格遵循合法、正当、必要、诚信和最小化原则处理您的个人信息。本隐私政策详细说明您在使用本平台各项功能时，我们收集、使用、存储、保护个人信息的规则以及您享有的法定权利。请您在使用服务前仔细阅读本政策；本平台实际运营主体名称及客服联系渠道以站点公示页面为准。</p><h2>二、我们如何收集与使用您的个人信息</h2><p>账号注册与登录：选择手机号登录时，我们收集您的手机号码及短信验证码核验结果以创建账号和保障登录安全。选择微信快捷登录或微信扫码登录时，我们通过微信官方网页授权获取您的微信应用标识与跨应用联合标识以识别账号；在您于微信授权弹窗明确同意后，我们还将获取您的微信昵称与头像并将头像安全转存至本站存储，仅用于新账号初始化或补全默认空白资料，绝不覆盖您主动修改过的自定义昵称与头像。您可随时在账号安全页解绑微信登录。</p><h2>三、订单交易、实名核验与公众号通知</h2><p>下单与支付：在您下单、充值、打赏、申请退款或提现时，我们收集商品规格、订单备注、支付流水号、交易金额及收款账户必要信息，用于完成履约、对账、退款及依法履行财务审计义务。游客下单时，我们收集您填写的手机号与查单凭据仅用于核验查单身份。实名核验：在您申请打手入驻或触发实名校验时，我们仅收集核验所需的最小身份信息并采用加密及脱敏摘要方式存储。公众号通知：微信通知订阅与微信登录完全独立，仅在您主动绑定公众号通知时记录对应角色的通知接收标识，您可随时按角色独立解绑而不影响正常登录。</p><h2>四、站内聊天合规审查与公开展示隐私</h2><p>站内聊天与安全风控：在您使用订单会话、客服沟通或提交售后投诉时，我们保存您主动发送的文字与图片凭证以支持履约沟通与纠纷举证。为履行网络安全法定义务并防范诈骗、涉黄、涉赌、外挂黑产等违法违规风险，平台可定期对脱敏隐藏手机号、证件号、邮箱与凭证后的站内文本聊天记录进行自动化合规风险排查，仅对检出的高风险线索留存最小化告警记录供安全人员复核。公开展示隐私：消费排行榜与评价展示均提供独立隐私控制开关，您可随时在消费展示页或评价提交时选择公开、匿名脱敏或关闭榜单展示。</p><h2>五、第三方服务与数据共享边界</h2><p>我们不会向任何无关第三方出售您的个人信息。仅为实现核心业务功能，在您触发对应场景时，我们会在必要最小范围内接入受信任的基础服务提供方，包括短信验证码发送通道、微信公众平台与微信开放平台授权接口、微信支付结算通道及实名核验服务商。上述服务仅在您实际使用对应功能时生效，我们均采用签名校验与加密传输保护数据安全。</p><h2>六、信息存储地点、期限与安全措施</h2><p>我们在中华人民共和国境内收集和产生的个人信息将存储于境内安全服务器。我们仅在实现服务目的及遵守法律法规（如电子商务法对交易记录不少于三年的保存要求）所必需的期限内保留您的信息，超出保存期限后将依法删除或进行不可逆匿名化处理。我们采取全站加密传输、密码单向哈希、核心密钥加密保管、分租户逻辑与物理隔离、数据库行锁事务控制及操作审计日志等多重技术与管理措施保障数据安全。</p><h2>七、您的个人信息主体权利与未成年人保护</h2><p>您可通过本平台个人中心、编辑资料、账号与安全、隐私与注销及消费展示页面，自主行使查阅、复制、更正、删除个人信息、调整榜单公开状态、独立解绑微信登录或公众号通知、撤回授权同意及注销账号等权利；如有进一步需求，也可通过本站公示的客服渠道联系运营人员，我们将在法定十五个工作日内核验并响应。本平台高度重视未成年人保护，若您为未满十八周岁的未成年人，请在法定监护人陪同指导下阅读本政策并在征得同意后使用相关功能；如发现误收集未成年人信息，我们将尽快依法删除。本政策如有重大更新，我们将在平台显著位置提示并重新征询您的同意。</p>';
UPDATE content_config
SET config_value = @delta_v020_privacy_policy, remark = '隐私政策'
WHERE config_key = 'privacy_policy'
  AND CAST(config_key AS BINARY) = CAST('privacy_policy' AS BINARY)
  AND (
    config_value IS NULL
    OR CAST(config_value AS BINARY) = CAST('<h2>个人信息处理者</h2><p>本页为通用说明，尚未列出本站完整的个人信息处理规则。实际处理者名称、联系和权利申请方式，请查阅本站运营者核实后公布的说明。</p><h2>处理目的、方式与范围</h2><p>选择手机号登录时，站点接收您填写的手机号，并按所选方式验证身份。若启用且您选择微信登录，站点使用微信授权结果识别或绑定账号。下单时，站点接收所选商品及您提交的必要订单资料，用于生成订单、提供服务及处理售后。游客下单时，填写的手机号和查单凭证信息用于验证查单身份。发起投诉或联系客服时，您主动提交的说明和材料用于处理相应请求。</p><h2>保存期限与第三方</h2><p>各类信息的实际保存期限、确定标准和到期处理方式，由运营者在本站正式隐私政策中说明。若启用短信、微信授权或第三方支付等服务，具体服务提供者、涉及的信息、处理目的和方式，以本站核实后公布的资料及对应服务页面为准。通用模板不代表本站启用了全部服务。</p><h2>您的权利</h2><p>您可使用本站提供的账户管理功能管理账号，也可通过运营者公开的权利申请渠道，依法请求查阅、复制、更正、删除个人信息、撤回同意或咨询与投诉。使用账户注销入口前，请阅读页面提示。</p>' AS BINARY)
    OR (OCTET_LENGTH(config_value) <= 16384 AND OCTET_LENGTH(REGEXP_REPLACE(LOWER(config_value), @delta_v020_legal_blank COLLATE utf8mb4_general_ci, '', 1, 0, 'c')) = 0)
  );
INSERT INTO content_config(config_key, config_value, remark)
SELECT 'privacy_policy', @delta_v020_privacy_policy, '隐私政策'
WHERE NOT EXISTS (SELECT 1 FROM content_config WHERE config_key = 'privacy_policy');
