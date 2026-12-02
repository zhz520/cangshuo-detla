-- Public profile preferences belong to the customer account, not the staff account.
SET NAMES utf8mb4;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='user' AND column_name='bio'), 'DO 0',
  'ALTER TABLE `user` ADD COLUMN `bio` VARCHAR(160) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='user' AND column_name='public_show_reviews'), 'DO 0',
  'ALTER TABLE `user` ADD COLUMN `public_show_reviews` TINYINT(1) NOT NULL DEFAULT 1');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='user' AND column_name='public_show_follows'), 'DO 0',
  'ALTER TABLE `user` ADD COLUMN `public_show_follows` TINYINT(1) NOT NULL DEFAULT 1');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='review' AND index_name='idx_review_public_author'), 'DO 0',
  'ALTER TABLE `review` ADD KEY `idx_review_public_author` (`user_id`,`anonymous`,`deleted`,`created_at`,`id`)');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
