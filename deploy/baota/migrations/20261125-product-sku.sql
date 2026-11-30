-- Add SKU inventory and one durable reservation per order. Keep for code rollback.
CREATE TABLE IF NOT EXISTS product_sku (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  product_id BIGINT NOT NULL,
  name VARCHAR(80) NOT NULL,
  price DECIMAL(12,2) NOT NULL,
  available_stock BIGINT NOT NULL,
  enabled BOOLEAN NOT NULL,
  revision BIGINT NOT NULL DEFAULT 1,
  UNIQUE KEY uk_product_sku_name (product_id,name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS order_sku_hold (
  order_id BIGINT NOT NULL PRIMARY KEY,
  sku_id BIGINT NOT NULL,
  released_at DATETIME NULL,
  KEY idx_order_sku_hold_sku (sku_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
