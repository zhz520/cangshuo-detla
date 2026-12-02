-- Additive only: existing category corners and automatic customer membership are preserved.
SET NAMES utf8mb4;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='category' AND column_name='icon_radius_enabled'), 'DO 0',
  'ALTER TABLE `category` ADD COLUMN `icon_radius_enabled` TINYINT(1) NOT NULL DEFAULT 1');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='category' AND column_name='icon_radius'), 'DO 0',
  'ALTER TABLE `category` ADD COLUMN `icon_radius` INT DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='user' AND column_name='manual_membership_level_id'), 'DO 0',
  'ALTER TABLE `user` ADD COLUMN `manual_membership_level_id` BIGINT DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
