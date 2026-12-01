-- Add promotion and product media settings, then seed only missing or blank legal pages.
SET NAMES utf8mb4;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='flash_sale_activity' AND column_name='exclusive_sale'), 'DO 0',
  'ALTER TABLE `flash_sale_activity` ADD COLUMN `exclusive_sale` TINYINT NOT NULL DEFAULT 0');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='flash_sale_activity' AND column_name='sync_product_status'), 'DO 0',
  'ALTER TABLE `flash_sale_activity` ADD COLUMN `sync_product_status` TINYINT NOT NULL DEFAULT 0');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='flash_sale_auto_status'), 'DO 0',
  'ALTER TABLE `product` ADD COLUMN `flash_sale_auto_status` TINYINT DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='flash_sale_activity' AND index_name='idx_flash_sale_sync'), 'DO 0',
  'ALTER TABLE `flash_sale_activity` ADD KEY `idx_flash_sale_sync` (`sync_product_status`,`status`,`ends_at`,`product_id`)');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='detail_media'), 'DO 0',
  'ALTER TABLE `product` ADD COLUMN `detail_media` VARCHAR(256) NULL DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

-- V010: reviewed default legal documents
SET @delta_v010_legal_blank = REPLACE('~p{White_Space}+|&(?:nbsp|#0*160|#x0*a0);|</?(?:p|div|span|strong|b|em|i|u|s|strike|h[1-4]|blockquote)~p{White_Space}*>|<br~p{White_Space}*/?>', '~', CHAR(92 USING utf8mb4));

SET @delta_v010_legal_user_agreement = '<h2>服务与运营者</h2><p>本页为通用说明，尚未列出本站完整的经营信息和服务条款。站点的实际运营者、联系方式，以及由其他经营者提供服务时的相关信息，请查阅本站公开的经营资料。</p><h2>下单与履约</h2><p>本站提供电竞服务浏览和下单入口。下单前请核对商品说明、所选规格、服务内容和结算页显示的应付金额。支付方式以结算时可用的渠道为准；订单详情可用于查看订单状态和服务进度。</p><h2>售后与争议</h2><p>需要取消、退款或反馈服务问题时，可查看订单详情中的相应入口，或通过本站公布的客服渠道联系运营者。请保留订单和沟通记录。可先与经营者协商，也可依法投诉、申请调解或通过其他法定途径解决争议。本说明不限制消费者依法享有的权利。</p>';
UPDATE content_config
SET config_value = @delta_v010_legal_user_agreement
WHERE config_key = 'user_agreement'
  AND CAST(config_key AS BINARY) = CAST('user_agreement' AS BINARY)
  AND CASE
    WHEN config_value IS NULL THEN TRUE
    WHEN OCTET_LENGTH(config_value) <= 16384
      THEN OCTET_LENGTH(REGEXP_REPLACE(LOWER(config_value), @delta_v010_legal_blank COLLATE utf8mb4_general_ci, '', 1, 0, 'c')) = 0
    ELSE FALSE
  END;
INSERT INTO content_config(config_key, config_value, remark)
SELECT 'user_agreement', @delta_v010_legal_user_agreement, '用户协议'
WHERE NOT EXISTS (SELECT 1 FROM content_config WHERE config_key = 'user_agreement');

SET @delta_v010_legal_privacy_policy = '<h2>个人信息处理者</h2><p>本页为通用说明，尚未列出本站完整的个人信息处理规则。实际处理者名称、联系和权利申请方式，请查阅本站运营者核实后公布的说明。</p><h2>处理目的、方式与范围</h2><p>选择手机号登录时，站点接收您填写的手机号，并按所选方式验证身份。若启用且您选择微信登录，站点使用微信授权结果识别或绑定账号。下单时，站点接收所选商品及您提交的必要订单资料，用于生成订单、提供服务及处理售后。游客下单时，填写的手机号和查单凭证信息用于验证查单身份。发起投诉或联系客服时，您主动提交的说明和材料用于处理相应请求。</p><h2>保存期限与第三方</h2><p>各类信息的实际保存期限、确定标准和到期处理方式，由运营者在本站正式隐私政策中说明。若启用短信、微信授权或第三方支付等服务，具体服务提供者、涉及的信息、处理目的和方式，以本站核实后公布的资料及对应服务页面为准。通用模板不代表本站启用了全部服务。</p><h2>您的权利</h2><p>您可使用本站提供的账户管理功能管理账号，也可通过运营者公开的权利申请渠道，依法请求查阅、复制、更正、删除个人信息、撤回同意或咨询与投诉。使用账户注销入口前，请阅读页面提示。</p>';
UPDATE content_config
SET config_value = @delta_v010_legal_privacy_policy
WHERE config_key = 'privacy_policy'
  AND CAST(config_key AS BINARY) = CAST('privacy_policy' AS BINARY)
  AND CASE
    WHEN config_value IS NULL THEN TRUE
    WHEN OCTET_LENGTH(config_value) <= 16384
      THEN OCTET_LENGTH(REGEXP_REPLACE(LOWER(config_value), @delta_v010_legal_blank COLLATE utf8mb4_general_ci, '', 1, 0, 'c')) = 0
    ELSE FALSE
  END;
INSERT INTO content_config(config_key, config_value, remark)
SELECT 'privacy_policy', @delta_v010_legal_privacy_policy, '隐私政策'
WHERE NOT EXISTS (SELECT 1 FROM content_config WHERE config_key = 'privacy_policy');

SET @delta_v010_legal_about_us = '<h2>站点与服务</h2><p>本站提供电竞服务浏览、订单查询与客服入口。本页为通用说明，不代表实际运营主体的身份、资质或服务承诺。运营者名称、经营地址、联系方式及依法应公开的其他信息，请查阅本站运营者公布的实际资料。</p><h2>联系与售后</h2><p>订单、退款和服务问题可从订单详情或本站公开的客服渠道咨询。个人信息处理说明及权利渠道请查阅本站正式隐私政策和运营者公开资料。</p>';
UPDATE content_config
SET config_value = @delta_v010_legal_about_us
WHERE config_key = 'about_us'
  AND CAST(config_key AS BINARY) = CAST('about_us' AS BINARY)
  AND CASE
    WHEN config_value IS NULL THEN TRUE
    WHEN OCTET_LENGTH(config_value) <= 16384
      THEN OCTET_LENGTH(REGEXP_REPLACE(LOWER(config_value), @delta_v010_legal_blank COLLATE utf8mb4_general_ci, '', 1, 0, 'c')) = 0
    ELSE FALSE
  END;
INSERT INTO content_config(config_key, config_value, remark)
SELECT 'about_us', @delta_v010_legal_about_us, '关于我们'
WHERE NOT EXISTS (SELECT 1 FROM content_config WHERE config_key = 'about_us');
