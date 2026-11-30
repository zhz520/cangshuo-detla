-- MySQL 8.4. Follow the ordered schema plan; never import a legacy dump into an existing database.
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS `product_sku` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `product_id` BIGINT NOT NULL,
  `name` VARCHAR(80) NOT NULL,
  `price` DECIMAL(12,2) NOT NULL,
  `available_stock` BIGINT NOT NULL,
  `enabled` BOOLEAN NOT NULL,
  `revision` BIGINT NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_product_sku_name` (`product_id`, `name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `order_sku_hold` (
  `order_id` BIGINT NOT NULL,
  `sku_id` BIGINT NOT NULL,
  `released_at` DATETIME NULL,
  PRIMARY KEY (`order_id`),
  KEY `idx_order_sku_hold_sku` (`sku_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='banner' AND column_name='title'), 'DO 0',
  'ALTER TABLE `banner` ADD COLUMN `title` VARCHAR(100) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='banner' AND column_name='subtitle'), 'DO 0',
  'ALTER TABLE `banner` ADD COLUMN `subtitle` VARCHAR(200) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='banner' AND column_name='button_text'), 'DO 0',
  'ALTER TABLE `banner` ADD COLUMN `button_text` VARCHAR(30) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='category' AND column_name='icon_size'), 'DO 0',
  'ALTER TABLE `category` ADD COLUMN `icon_size` INT NOT NULL DEFAULT 56');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='chat_session' AND column_name='rating'), 'DO 0',
  'ALTER TABLE `chat_session` ADD COLUMN `rating` tinyint DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='chat_session' AND column_name='rating_comment'), 'DO 0',
  'ALTER TABLE `chat_session` ADD COLUMN `rating_comment` varchar(500) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='chat_session' AND column_name='rated_at'), 'DO 0',
  'ALTER TABLE `chat_session` ADD COLUMN `rated_at` datetime DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='member_tier'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `member_tier` varchar(32) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='member_discount_rate'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `member_discount_rate` decimal(5,4) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='member_discount_amount'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `member_discount_amount` decimal(10,2) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='coupon_id'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `coupon_id` bigint DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='coupon_name'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `coupon_name` varchar(80) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='coupon_discount_amount'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `coupon_discount_amount` decimal(10,2) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='base_amount'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `base_amount` DECIMAL(10,2) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='price_increase_rate'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `price_increase_rate` DECIMAL(5,2) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='price_increase_amount'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `price_increase_amount` DECIMAL(10,2) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='requested_player_level_id'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `requested_player_level_id` INT DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='player_level_name'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `player_level_name` VARCHAR(30) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='cs_id'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `cs_id` BIGINT DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_player' AND column_name='invited_by_type'), 'DO 0',
  'ALTER TABLE `order_player` ADD COLUMN `invited_by_type` varchar(16) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_player' AND column_name='replaces_participant_id'), 'DO 0',
  'ALTER TABLE `order_player` ADD COLUMN `replaces_participant_id` bigint DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='payment' AND column_name='wx_app_id'), 'DO 0',
  'ALTER TABLE `payment` ADD COLUMN `wx_app_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='player' AND column_name='level'), 'DO 0',
  'ALTER TABLE `player` ADD COLUMN `level` int NOT NULL DEFAULT ''1''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='player' AND column_name='introduction'), 'DO 0',
  'ALTER TABLE `player` ADD COLUMN `introduction` varchar(1000) NOT NULL DEFAULT ''''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='player' AND column_name='cover_image'), 'DO 0',
  'ALTER TABLE `player` ADD COLUMN `cover_image` varchar(512) NOT NULL DEFAULT ''''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='player' AND column_name='album_images'), 'DO 0',
  'ALTER TABLE `player` ADD COLUMN `album_images` text');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='player' AND column_name='story'), 'DO 0',
  'ALTER TABLE `player` ADD COLUMN `story` text');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='player' AND column_name='voice_url'), 'DO 0',
  'ALTER TABLE `player` ADD COLUMN `voice_url` varchar(512) NOT NULL DEFAULT ''''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='player' AND column_name='voice_duration'), 'DO 0',
  'ALTER TABLE `player` ADD COLUMN `voice_duration` int NOT NULL DEFAULT 0');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='player' AND column_name='deposit_override_amount'), 'DO 0',
  'ALTER TABLE `player` ADD COLUMN `deposit_override_amount` decimal(10,2) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='player' AND column_name='grab_captcha_override'), 'DO 0',
  'ALTER TABLE `player` ADD COLUMN `grab_captcha_override` TINYINT NOT NULL DEFAULT -1');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='player' AND column_name='price_increase_rate'), 'DO 0',
  'ALTER TABLE `player` ADD COLUMN `price_increase_rate` DECIMAL(5,2) NOT NULL DEFAULT -1');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='player_wallet' AND column_name='pending_income'), 'DO 0',
  'ALTER TABLE `player_wallet` ADD COLUMN `pending_income` decimal(12,2) NOT NULL DEFAULT ''0.00''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='service_duration'), 'DO 0',
  'ALTER TABLE `product` ADD COLUMN `service_duration` varchar(80) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='service_method'), 'DO 0',
  'ALTER TABLE `product` ADD COLUMN `service_method` varchar(160) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='service_notice'), 'DO 0',
  'ALTER TABLE `product` ADD COLUMN `service_notice` varchar(300) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='statistics_daily' AND column_name='new_user_count'), 'DO 0',
  'ALTER TABLE `statistics_daily` ADD COLUMN `new_user_count` int NOT NULL DEFAULT ''0''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='statistics_daily' AND column_name='active_user_count'), 'DO 0',
  'ALTER TABLE `statistics_daily` ADD COLUMN `active_user_count` int NOT NULL DEFAULT ''0''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='statistics_daily' AND column_name='new_order_count'), 'DO 0',
  'ALTER TABLE `statistics_daily` ADD COLUMN `new_order_count` int NOT NULL DEFAULT ''0''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='statistics_daily' AND column_name='completed_order_count'), 'DO 0',
  'ALTER TABLE `statistics_daily` ADD COLUMN `completed_order_count` int NOT NULL DEFAULT ''0''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='statistics_daily' AND column_name='cancelled_order_count'), 'DO 0',
  'ALTER TABLE `statistics_daily` ADD COLUMN `cancelled_order_count` int NOT NULL DEFAULT ''0''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='statistics_daily' AND column_name='total_amount'), 'DO 0',
  'ALTER TABLE `statistics_daily` ADD COLUMN `total_amount` decimal(12,2) NOT NULL DEFAULT ''0.00''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='statistics_daily' AND column_name='platform_income'), 'DO 0',
  'ALTER TABLE `statistics_daily` ADD COLUMN `platform_income` decimal(12,2) NOT NULL DEFAULT ''0.00''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='statistics_daily' AND column_name='player_income'), 'DO 0',
  'ALTER TABLE `statistics_daily` ADD COLUMN `player_income` decimal(12,2) NOT NULL DEFAULT ''0.00''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='statistics_daily' AND column_name='new_player_count'), 'DO 0',
  'ALTER TABLE `statistics_daily` ADD COLUMN `new_player_count` int NOT NULL DEFAULT ''0''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='statistics_daily' AND column_name='active_player_count'), 'DO 0',
  'ALTER TABLE `statistics_daily` ADD COLUMN `active_player_count` int NOT NULL DEFAULT ''0''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='statistics_daily' AND column_name='new_complaint_count'), 'DO 0',
  'ALTER TABLE `statistics_daily` ADD COLUMN `new_complaint_count` int NOT NULL DEFAULT ''0''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='statistics_daily' AND column_name='avg_order_amount'), 'DO 0',
  'ALTER TABLE `statistics_daily` ADD COLUMN `avg_order_amount` decimal(10,2) NOT NULL DEFAULT ''0.00''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='statistics_daily' AND column_name='created_at'), 'DO 0',
  'ALTER TABLE `statistics_daily` ADD COLUMN `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='user' AND column_name='is_guest'), 'DO 0',
  'ALTER TABLE `user` ADD COLUMN `is_guest` tinyint NOT NULL DEFAULT ''0''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='user' AND column_name='password'), 'DO 0',
  'ALTER TABLE `user` ADD COLUMN `password` VARCHAR(100) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='user' AND column_name='auth_version'), 'DO 0',
  'ALTER TABLE `user` ADD COLUMN `auth_version` BIGINT NOT NULL DEFAULT 0');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='player_level' AND column_name='grab_captcha_required'), 'DO 0',
  'ALTER TABLE `player_level` ADD COLUMN `grab_captcha_required` TINYINT NOT NULL DEFAULT 1');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='player_level' AND column_name='price_increase_rate'), 'DO 0',
  'ALTER TABLE `player_level` ADD COLUMN `price_increase_rate` DECIMAL(5,2) NOT NULL DEFAULT 0');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='player_level' AND column_name='withdraw_deposit_amount'), 'DO 0',
  'ALTER TABLE `player_level` ADD COLUMN `withdraw_deposit_amount` DECIMAL(10,2) NOT NULL DEFAULT 0');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='identity_verification' AND column_name='failed_attempts'), 'DO 0',
  'ALTER TABLE `identity_verification` ADD COLUMN `failed_attempts` INT NOT NULL DEFAULT 0');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='identity_verification' AND column_name='last_failed_at'), 'DO 0',
  'ALTER TABLE `identity_verification` ADD COLUMN `last_failed_at` TIMESTAMP NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='identity_verification' AND column_name='locked_until'), 'DO 0',
  'ALTER TABLE `identity_verification` ADD COLUMN `locked_until` TIMESTAMP NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='identity_verification' AND column_name='privacy_version'), 'DO 0',
  'ALTER TABLE `identity_verification` ADD COLUMN `privacy_version` VARCHAR(32) NOT NULL DEFAULT ''''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='identity_verification' AND column_name='privacy_accepted_at'), 'DO 0',
  'ALTER TABLE `identity_verification` ADD COLUMN `privacy_accepted_at` TIMESTAMP NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='sms_notice_queue' AND column_name='delivery_key'), 'DO 0',
  'ALTER TABLE `sms_notice_queue` ADD COLUMN `delivery_key` VARCHAR(64) NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='wechat_notice_queue' AND column_name='dedupe_key'), 'DO 0',
  'ALTER TABLE `wechat_notice_queue` ADD COLUMN `dedupe_key` VARCHAR(64) NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='wechat_notice_queue' AND column_name='approval_operator'), 'DO 0',
  'ALTER TABLE `wechat_notice_queue` ADD COLUMN `approval_operator` VARCHAR(128) NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='wechat_notice_queue' AND column_name='approval_epoch_ms'), 'DO 0',
  'ALTER TABLE `wechat_notice_queue` ADD COLUMN `approval_epoch_ms` BIGINT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='order' AND index_name='idx_order_cs'), 'DO 0',
  'ALTER TABLE `order` ADD KEY `idx_order_cs` (`cs_id`)');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

INSERT INTO wechat_official_binding_conflict_backup(user_type,user_id,openid)
SELECT b.user_type,b.user_id,b.openid FROM wechat_official_binding b
JOIN (SELECT openid FROM wechat_official_binding GROUP BY openid HAVING COUNT(*)>1) conflicts ON conflicts.openid=b.openid
WHERE NOT EXISTS (SELECT 1 FROM wechat_official_binding_conflict_backup saved
                  WHERE saved.user_id=b.user_id AND CAST(saved.user_type AS BINARY)=CAST(b.user_type AS BINARY));
CREATE TEMPORARY TABLE IF NOT EXISTS delta_guard_binding_conflicts (ok TINYINT NOT NULL PRIMARY KEY);
INSERT IGNORE INTO delta_guard_binding_conflicts VALUES(0);
INSERT INTO delta_guard_binding_conflicts SELECT 0 WHERE EXISTS(SELECT 1 FROM wechat_official_binding GROUP BY openid HAVING COUNT(*)>1);

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='wechat_official_binding' AND index_name='uk_wechat_official_openid'), 'DO 0',
  'ALTER TABLE `wechat_official_binding` ADD UNIQUE KEY `uk_wechat_official_openid` (`openid`)');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='wechat_notice_queue' AND index_name='uk_wechat_notice_dedupe'), 'DO 0',
  'ALTER TABLE `wechat_notice_queue` ADD UNIQUE KEY `uk_wechat_notice_dedupe` (`dedupe_key`)');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='wechat_notice_queue' AND index_name='idx_wechat_notice_delivery'), 'DO 0',
  'ALTER TABLE `wechat_notice_queue` ADD KEY `idx_wechat_notice_delivery` (`status`, `next_at`)');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='chat_session' AND column_name='active_pair_slot'), 'DO 0',
  'ALTER TABLE `chat_session` ADD COLUMN `active_pair_slot` tinyint GENERATED ALWAYS AS (CASE WHEN `status`=''ACTIVE'' THEN 1 ELSE NULL END)');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='chat_session' AND index_name='uk_chat_session_active_pair'), 'DO 0',
  'ALTER TABLE `chat_session` ADD UNIQUE KEY `uk_chat_session_active_pair` (`id1`, `id2`, `active_pair_slot`)');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='user_coupon' AND index_name='idx_user_coupon_user_status'), 'DO 0',
  'ALTER TABLE `user_coupon` ADD KEY `idx_user_coupon_user_status` (`user_id`, `status`)');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='user_coupon' AND index_name='idx_user_coupon_user_template'), 'DO 0',
  'ALTER TABLE `user_coupon` ADD KEY `idx_user_coupon_user_template` (`user_id`, `template_id`)');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
