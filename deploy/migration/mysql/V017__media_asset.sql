-- V017: tenant-local metadata only. No file scans, backfills or existing-row changes.
-- Match filesystem path spelling exactly, including case, accents and trailing spaces.
CREATE TABLE IF NOT EXISTS `media_asset` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `path` VARCHAR(512) COLLATE utf8mb4_0900_bin NOT NULL,
  `name` VARCHAR(200) NOT NULL,
  `size_bytes` BIGINT NOT NULL,
  `width` INT NOT NULL,
  `height` INT NOT NULL,
  `mime` VARCHAR(64) NOT NULL,
  `pinned` BOOLEAN NOT NULL DEFAULT FALSE,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_media_asset_path` (`path`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;
