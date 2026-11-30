-- Add order administration metadata only. Preserve tenant settings and financial history.
SET NAMES utf8mb4;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='deleted'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `deleted` TINYINT NOT NULL DEFAULT 0');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='order_source'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `order_source` VARCHAR(24) NOT NULL DEFAULT ''ONLINE''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='wechat_notice_queue' AND column_name='refund_request_id'), 'DO 0',
  'ALTER TABLE `wechat_notice_queue` ADD COLUMN `refund_request_id` BIGINT DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='sms_notice_queue' AND column_name='refund_request_id'), 'DO 0',
  'ALTER TABLE `sms_notice_queue` ADD COLUMN `refund_request_id` BIGINT DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='wechat_notice_queue' AND index_name='idx_wechat_notice_refund'), 'DO 0',
  'ALTER TABLE `wechat_notice_queue` ADD KEY `idx_wechat_notice_refund` (`order_id`,`refund_request_id`)');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='sms_notice_queue' AND index_name='idx_sms_notice_refund'), 'DO 0',
  'ALTER TABLE `sms_notice_queue` ADD KEY `idx_sms_notice_refund` (`order_id`,`refund_request_id`)');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

INSERT INTO sys_config(config_key,config_name,config_value,value_type,config_group,remark)
SELECT 'chat.sms_remind.enabled','启用聊天短信提醒','true','boolean','短信配置','控制会话内的短信提醒，不影响登录验证码及其他短信通知'
WHERE NOT EXISTS (SELECT 1 FROM sys_config WHERE config_key='chat.sms_remind.enabled');
