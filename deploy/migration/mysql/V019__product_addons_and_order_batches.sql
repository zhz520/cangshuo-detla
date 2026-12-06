-- V019: 商品附加服务加价项 + 跨商品合并结算批次 + 期望开黑时间
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS `product_addon` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '附加服务ID',
  `product_id` BIGINT NOT NULL COMMENT '商品ID',
  `name` VARCHAR(80) NOT NULL COMMENT '附加服务名称',
  `price` DECIMAL(10,2) NOT NULL COMMENT '加价金额',
  `description` VARCHAR(200) NULL COMMENT '简要说明',
  `sort_order` INT NOT NULL DEFAULT 0 COMMENT '排序（越小越靠前）',
  `enabled` TINYINT(1) NOT NULL DEFAULT 1 COMMENT '是否启用',
  `revision` BIGINT NOT NULL DEFAULT 1 COMMENT '乐观锁版本号',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY `uk_product_addon_name` (product_id, name),
  KEY `idx_product_addon_product_sort` (product_id, enabled, sort_order, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE IF NOT EXISTS `order_batch` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '批次ID',
  `batch_no` VARCHAR(64) NOT NULL COMMENT '合并结算批次号',
  `user_id` BIGINT NOT NULL COMMENT '买家用户ID',
  `total_amount` DECIMAL(10,2) NOT NULL COMMENT '批次总应付金额',
  `item_count` INT NOT NULL COMMENT '子订单数量',
  `status` VARCHAR(32) NOT NULL DEFAULT 'PENDING_PAYMENT' COMMENT '批次状态',
  `pay_method` VARCHAR(32) NULL COMMENT '支付方式',
  `pay_deadline` DATETIME NULL COMMENT '最晚支付时间',
  `paid_at` DATETIME NULL COMMENT '完成支付时间',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY `uk_order_batch_no` (batch_no),
  KEY `idx_order_batch_user_created` (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='addon_info'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `addon_info` TEXT NULL COMMENT ''下单时快照的附加服务JSON''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='addon_amount'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `addon_amount` DECIMAL(10,2) NOT NULL DEFAULT 0.00 COMMENT ''附加服务加价总额''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='preferred_time'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `preferred_time` VARCHAR(120) NULL COMMENT ''买家期望开黑/预约时段''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order' AND column_name='batch_no'), 'DO 0',
  'ALTER TABLE `order` ADD COLUMN `batch_no` VARCHAR(64) NULL COMMENT ''合并结算批次号''');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='order' AND index_name='idx_order_batch_no'), 'DO 0',
  'ALTER TABLE `order` ADD KEY `idx_order_batch_no` (`batch_no`)');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
