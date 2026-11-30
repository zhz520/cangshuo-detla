-- Daily handoff windows are configured by staff ID in CS routing; do not seed tenant identities.
SET @delta_ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='chat_session' AND column_name='transfer_version'), 'DO 0',
  'ALTER TABLE `chat_session` ADD COLUMN `transfer_version` bigint NOT NULL DEFAULT 0');
PREPARE delta_step FROM @delta_ddl; EXECUTE delta_step; DEALLOCATE PREPARE delta_step;

CREATE TABLE IF NOT EXISTS `staff_shift_window` (
  `admin_id` BIGINT NOT NULL,
  `start_time` TIME NOT NULL,
  `end_time` TIME NOT NULL,
  PRIMARY KEY (`admin_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE IF NOT EXISTS `chat_session_order` (
  `session_id` BIGINT NOT NULL,
  `order_id` BIGINT NOT NULL,
  PRIMARY KEY (`session_id`, `order_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

CREATE TABLE IF NOT EXISTS `chat_session_handoff` (
  `session_id` BIGINT NOT NULL,
  `transfer_version` BIGINT NOT NULL,
  `from_cs` BIGINT NOT NULL,
  `to_cs` BIGINT NOT NULL,
  `note` VARCHAR(500) NOT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`session_id`, `transfer_version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

-- Only reconstruct an association when an existing order card, its customer and its
-- current owner agree. Never assign an order based on a client-supplied ID alone.
INSERT IGNORE INTO chat_session_order (session_id,order_id)
SELECT DISTINCT s.id,o.id
FROM chat_session s
JOIN chat_message m ON m.session_id=s.id AND m.type='ORDER'
JOIN `order` o ON s.id1=1000000000+o.user_id
 AND CAST(o.id AS CHAR)=JSON_UNQUOTE(JSON_EXTRACT(IF(JSON_VALID(m.content),m.content,'{}'),'$.id'))
WHERE s.status='ACTIVE' AND s.id2 BETWEEN 3000000001 AND 3999999999
 AND (o.cs_id IS NULL OR s.id2=3000000000+o.cs_id);
