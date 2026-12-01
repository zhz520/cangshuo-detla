-- Add the public-by-default review flag and optional staff-managed display nickname.
SET NAMES utf8mb4;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='review' AND column_name='anonymous'), 'DO 0',
  'ALTER TABLE `review` ADD COLUMN `anonymous` TINYINT NOT NULL DEFAULT 0');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='review' AND column_name='display_nickname'), 'DO 0',
  'ALTER TABLE `review` ADD COLUMN `display_nickname` VARCHAR(100) DEFAULT NULL');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='player' AND column_name='review_count'), 'DO 0',
  'ALTER TABLE `player` ADD COLUMN `review_count` INT NOT NULL DEFAULT 0');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

-- V011: normalize an existing review flag, preserving established 0 and 1
UPDATE `review` SET `anonymous`=0 WHERE `anonymous` IS NULL;
UPDATE `review` SET `anonymous`=1 WHERE CAST(`anonymous` AS CHAR) NOT IN ('0','1');
SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='review' AND column_name='anonymous'
  AND data_type='tinyint' AND column_type IN ('tinyint','tinyint(1)') AND is_nullable='NO' AND column_default='0'), 'DO 0',
  'ALTER TABLE `review` MODIFY COLUMN `anonymous` TINYINT NOT NULL DEFAULT 0');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

-- Rebuild the new player count from all non-deleted reviews (including anonymous ones).
UPDATE `player` p
LEFT JOIN (SELECT player_id, COUNT(*) AS total FROM `review` WHERE deleted=0 GROUP BY player_id) r
  ON r.player_id=p.id
SET p.review_count=COALESCE(r.total,0)
WHERE p.review_count<>COALESCE(r.total,0);
