-- Tenant-local observation only. No keys, defaults or triggers on order or money tables.
CREATE TABLE IF NOT EXISTS `grab_risk_event` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `player_id` BIGINT NOT NULL,
  `order_id` BIGINT NOT NULL,
  `mode` VARCHAR(12) GENERATED ALWAYS AS ('OBSERVE') STORED,
  `event_type` VARCHAR(32) NOT NULL,
  `occurred_at` DATETIME(6) NOT NULL,
  `status` VARCHAR(16) NOT NULL DEFAULT 'OPEN',
  `whitelist_hit` TINYINT NOT NULL DEFAULT 0,
  `reviewed_by` BIGINT DEFAULT NULL,
  `reviewed_at` DATETIME(6) DEFAULT NULL,
  `note` VARCHAR(240) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_grab_risk_player` (`player_id`, `id`),
  KEY `idx_grab_risk_reason` (`event_type`, `id`),
  KEY `idx_grab_risk_status` (`status`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

-- Changes close the old interval rather than erasing it: queued events use the rule at observation time.
CREATE TABLE IF NOT EXISTS `grab_risk_whitelist` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `player_id` BIGINT NOT NULL,
  `starts_at` DATETIME(6) NOT NULL,
  `expires_at` DATETIME(6) NOT NULL,
  `created_by` BIGINT NOT NULL,
  `revoked_by` BIGINT DEFAULT NULL,
  `revision_of` BIGINT DEFAULT NULL,
  `closed_at` DATETIME(6) DEFAULT NULL,
  `reason` VARCHAR(240) NOT NULL,
  `open_player_id` BIGINT GENERATED ALWAYS AS (IF(`closed_at` IS NULL,`player_id`,NULL)) STORED,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_grab_risk_open_player` (`open_player_id`),
  KEY `idx_grab_risk_interval` (`player_id`, `starts_at`, `expires_at`),
  KEY `idx_grab_risk_open` (`closed_at`, `expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;
