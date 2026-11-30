-- Add only missing V001 objects. Never print or deduplicate admin phones.
SET NAMES utf8mb4;
CREATE TEMPORARY TABLE IF NOT EXISTS delta_guard_admin_phone (ok TINYINT PRIMARY KEY);
INSERT IGNORE INTO delta_guard_admin_phone VALUES(0);
INSERT INTO delta_guard_admin_phone SELECT 0 WHERE NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='admin' AND column_name='phone_unique') AND EXISTS (SELECT 1 FROM admin WHERE phone COLLATE utf8mb4_general_ci <> '' GROUP BY phone COLLATE utf8mb4_general_ci HAVING COUNT(*)>1);
SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='admin' AND column_name='phone_unique'), 'DO 0',
  'ALTER TABLE `admin` ADD COLUMN `phone_unique` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci GENERATED ALWAYS AS (if((`phone` = ''''),NULL,`phone`)) STORED');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='invite_relation' AND index_name='idx_invite_relation_inviter'), 'DO 0',
  'ALTER TABLE `invite_relation` ADD KEY `idx_invite_relation_inviter` (`inviter_id`, `status`)');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='invite_reward_debt' AND index_name='idx_invite_reward_debt_inviter'), 'DO 0',
  'ALTER TABLE `invite_reward_debt` ADD KEY `idx_invite_reward_debt_inviter` (`inviter_id`, `status`)');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
