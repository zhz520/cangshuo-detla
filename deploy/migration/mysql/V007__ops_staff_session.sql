-- Persistent staff revocation epoch. Never reset existing account epochs on repeat.
SET NAMES utf8mb4;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='admin' AND column_name='auth_version'), 'DO 0',
  'ALTER TABLE `admin` ADD COLUMN `auth_version` BIGINT NOT NULL DEFAULT 0');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
