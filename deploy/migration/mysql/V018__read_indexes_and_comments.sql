-- V018: online read indexes and table comments. No business data writes.
SET NAMES utf8mb4;
SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='order' AND index_name='idx_order_hall_created'), 'DO 0',
  'ALTER TABLE `order` ADD INDEX `idx_order_hall_created` (`status`,`deleted`,`player_id`,`created_at`), ALGORITHM=INPLACE, LOCK=NONE');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='chat_session' AND index_name='idx_chat_session_peer_recent'), 'DO 0',
  'ALTER TABLE `chat_session` ADD INDEX `idx_chat_session_peer_recent` (`id1`,`status`,`last_message_at`), ALGORITHM=INPLACE, LOCK=NONE');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='media_asset' AND index_name='idx_media_asset_created'), 'DO 0',
  'ALTER TABLE `media_asset` ADD INDEX `idx_media_asset_created` (`created_at`), ALGORITHM=INPLACE, LOCK=NONE');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='user' AND BINARY table_comment=BINARY '客户账号与公开资料'), 'DO 0',
  'ALTER TABLE `user` COMMENT=''客户账号与公开资料'', ALGORITHM=INPLACE, LOCK=NONE');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='product' AND BINARY table_comment=BINARY '商品及可售状态'), 'DO 0',
  'ALTER TABLE `product` COMMENT=''商品及可售状态'', ALGORITHM=INPLACE, LOCK=NONE');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='order' AND BINARY table_comment=BINARY '订单主记录与履约状态'), 'DO 0',
  'ALTER TABLE `order` COMMENT=''订单主记录与履约状态'', ALGORITHM=INPLACE, LOCK=NONE');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='payment' AND BINARY table_comment=BINARY '支付单与渠道交易记录'), 'DO 0',
  'ALTER TABLE `payment` COMMENT=''支付单与渠道交易记录'', ALGORITHM=INPLACE, LOCK=NONE');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='transaction' AND BINARY table_comment=BINARY '客户余额流水'), 'DO 0',
  'ALTER TABLE `transaction` COMMENT=''客户余额流水'', ALGORITHM=INPLACE, LOCK=NONE');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='order_settlement_ledger' AND BINARY table_comment=BINARY '订单结算账本'), 'DO 0',
  'ALTER TABLE `order_settlement_ledger` COMMENT=''订单结算账本'', ALGORITHM=INPLACE, LOCK=NONE');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='chat_session' AND BINARY table_comment=BINARY '客服会话与参与者'), 'DO 0',
  'ALTER TABLE `chat_session` COMMENT=''客服会话与参与者'', ALGORITHM=INPLACE, LOCK=NONE');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='media_asset' AND BINARY table_comment=BINARY '租户公开媒体索引'), 'DO 0',
  'ALTER TABLE `media_asset` COMMENT=''租户公开媒体索引'', ALGORITHM=INPLACE, LOCK=NONE');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='media_asset' AND column_name='path' AND BINARY column_comment=BINARY '租户内公开文件的精确访问路径'), 'DO 0',
  'ALTER TABLE `media_asset` MODIFY COLUMN `path` VARCHAR(512) COLLATE utf8mb4_0900_bin NOT NULL COMMENT ''租户内公开文件的精确访问路径'', ALGORITHM=INPLACE, LOCK=NONE');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='media_asset' AND column_name='size_bytes' AND BINARY column_comment=BINARY '原始媒体文件字节数'), 'DO 0',
  'ALTER TABLE `media_asset` MODIFY COLUMN `size_bytes` BIGINT NOT NULL COMMENT ''原始媒体文件字节数'', ALGORITHM=INPLACE, LOCK=NONE');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;
