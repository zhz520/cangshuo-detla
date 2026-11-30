-- Add immutable approval metadata; do not backfill old notifications.
SET @stmt = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()
  AND table_name='wechat_notice_queue' AND column_name='approval_operator')=0,
  'ALTER TABLE wechat_notice_queue ADD COLUMN approval_operator VARCHAR(128) NULL', 'SELECT 1');
PREPARE migration FROM @stmt;
EXECUTE migration;
DEALLOCATE PREPARE migration;

SET @stmt = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()
  AND table_name='wechat_notice_queue' AND column_name='approval_epoch_ms')=0,
  'ALTER TABLE wechat_notice_queue ADD COLUMN approval_epoch_ms BIGINT NULL', 'SELECT 1');
PREPARE migration FROM @stmt;
EXECUTE migration;
DEALLOCATE PREPARE migration;
