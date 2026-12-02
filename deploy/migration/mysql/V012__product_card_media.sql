-- Per-product card preview override. Existing products inherit the site's settings.
SET NAMES utf8mb4;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='product' AND column_name='card_media'), 'DO 0',
  'ALTER TABLE `product` ADD COLUMN `card_media` VARCHAR(256) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
