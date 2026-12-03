-- V016: tenant-local additive product rules and lucky wheel. No business row rewrites.
SET NAMES utf8mb4;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='pre_order_notice'), 'DO 0',
  'ALTER TABLE `product` ADD COLUMN `pre_order_notice` MEDIUMTEXT DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='min_order_quantity'), 'DO 0',
  'ALTER TABLE `product` ADD COLUMN `min_order_quantity` INT NOT NULL DEFAULT 1');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='max_order_quantity'), 'DO 0',
  'ALTER TABLE `product` ADD COLUMN `max_order_quantity` INT NOT NULL DEFAULT 0');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='virtual_sales'), 'DO 0',
  'ALTER TABLE `product` ADD COLUMN `virtual_sales` INT NOT NULL DEFAULT 0');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='show_sales'), 'DO 0',
  'ALTER TABLE `product` ADD COLUMN `show_sales` TINYINT(1) NOT NULL DEFAULT 1');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='price_hike_enabled'), 'DO 0',
  'ALTER TABLE `product` ADD COLUMN `price_hike_enabled` TINYINT(1) NOT NULL DEFAULT 0');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='price_hike_step_sales'), 'DO 0',
  'ALTER TABLE `product` ADD COLUMN `price_hike_step_sales` INT DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='price_hike_amount'), 'DO 0',
  'ALTER TABLE `product` ADD COLUMN `price_hike_amount` DECIMAL(10,2) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='price_hike_cap'), 'DO 0',
  'ALTER TABLE `product` ADD COLUMN `price_hike_cap` DECIMAL(10,2) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='lucky_wheel_enabled'), 'DO 0',
  'ALTER TABLE `product` ADD COLUMN `lucky_wheel_enabled` TINYINT(1) NOT NULL DEFAULT 0');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='lucky_wheel_id'), 'DO 0',
  'ALTER TABLE `product` ADD COLUMN `lucky_wheel_id` BIGINT DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='quantity'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `quantity` INT NOT NULL DEFAULT 1');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='notice_revision'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `notice_revision` CHAR(64) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_sku_hold' AND column_name='quantity'), 'DO 0',
  'ALTER TABLE `order_sku_hold` ADD COLUMN `quantity` INT NOT NULL DEFAULT 1');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

-- V016 lucky wheel tables. Run once per tenant schema; safe to re-run.
-- Product association columns are owned by the product/V016 integrator.
CREATE TABLE IF NOT EXISTS `lucky_wheel_activity` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `name` VARCHAR(100) NOT NULL,
  `enabled` TINYINT(1) NOT NULL DEFAULT 0,
  `max_chances_per_user` INT NOT NULL,
  `rules` VARCHAR(2000) NOT NULL DEFAULT '',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE IF NOT EXISTS `lucky_wheel_prize` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `activity_id` BIGINT NOT NULL,
  `name` VARCHAR(100) NOT NULL,
  `icon` VARCHAR(500) NOT NULL DEFAULT '',
  `type` VARCHAR(16) NOT NULL,
  `coupon_id` BIGINT NULL,
  `weight` INT NOT NULL,
  `total_stock` INT NOT NULL DEFAULT 0,
  `remaining_stock` INT NOT NULL DEFAULT 0,
  `sort_order` INT NOT NULL DEFAULT 0,
  `active` TINYINT(1) NOT NULL DEFAULT 1,
  PRIMARY KEY (id),
  KEY `idx_lwp_activity` (activity_id, active, sort_order, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE IF NOT EXISTS `lucky_wheel_chance` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `order_id` BIGINT NOT NULL,
  `user_id` BIGINT NOT NULL,
  `activity_id` BIGINT NOT NULL,
  `status` VARCHAR(16) NOT NULL DEFAULT 'AVAILABLE',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `used_at` DATETIME NULL,
  `voided_at` DATETIME NULL,
  PRIMARY KEY (id),
  UNIQUE KEY `uk_lwc_order` (order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE IF NOT EXISTS `lucky_wheel_record` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `chance_id` BIGINT NOT NULL,
  `order_id` BIGINT NOT NULL,
  `user_id` BIGINT NOT NULL,
  `activity_id` BIGINT NOT NULL,
  `prize_id` BIGINT NOT NULL,
  `prize_name` VARCHAR(100) NOT NULL,
  `prize_icon` VARCHAR(500) NOT NULL DEFAULT '',
  `type` VARCHAR(16) NOT NULL,
  `status` VARCHAR(16) NOT NULL,
  `user_coupon_id` BIGINT NULL,
  `fulfilled_by` BIGINT NULL,
  `fulfilled_at` DATETIME NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY `uk_lwr_chance` (chance_id),
  KEY `idx_lwr_user_activity` (user_id, activity_id, id),
  KEY `idx_lwr_activity` (activity_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;
