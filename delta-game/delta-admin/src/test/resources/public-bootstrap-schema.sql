-- Only loaded by PublicBootstrapIntegrationTest into its two private H2 databases.
DROP TABLE IF EXISTS sys_config, banner, category, product_sku, product, `order`, payment;
CREATE TABLE sys_config (
    id BIGINT AUTO_INCREMENT PRIMARY KEY, config_key VARCHAR(100) UNIQUE, config_value VARCHAR(512)
);
CREATE TABLE banner (
    id BIGINT PRIMARY KEY, image_url VARCHAR(100), title VARCHAR(100), subtitle VARCHAR(100), button_text VARCHAR(40),
    link_type VARCHAR(24), link_value VARCHAR(100), sort_order INT, status INT, start_time TIMESTAMP,
    end_time TIMESTAMP, deleted INT DEFAULT 0, created_at TIMESTAMP, updated_at TIMESTAMP
);
CREATE TABLE category (
    id BIGINT PRIMARY KEY, parent_id BIGINT, name VARCHAR(100), icon VARCHAR(100), icon_size INT, icon_radius_enabled BOOLEAN NOT NULL DEFAULT TRUE, icon_radius INT,
    sort_order INT, status INT, deleted INT DEFAULT 0, created_at TIMESTAMP, updated_at TIMESTAMP
);
CREATE TABLE product (
    id BIGINT PRIMARY KEY, category_id BIGINT, name VARCHAR(100), subtitle VARCHAR(100), cover_image VARCHAR(100),
    price DECIMAL(10,2), status INT, sort_order INT, sales_count INT, is_recommend INT, recommend_category_id BIGINT,
    description CLOB, service_content VARCHAR(100), service_duration VARCHAR(80), service_method VARCHAR(80),
    service_notice VARCHAR(100), detail CLOB, images CLOB, detail_media VARCHAR(256), card_media VARCHAR(256), avg_rating DECIMAL(3,2), review_count INT,
    commission_rate DECIMAL(4,2), per_user_limit_type INT, per_user_limit_enabled INT, per_user_limit_count INT,
    pre_order_notice CLOB, min_order_quantity INT NOT NULL DEFAULT 1, max_order_quantity INT NOT NULL DEFAULT 0,
    virtual_sales INT NOT NULL DEFAULT 0, show_sales BOOLEAN NOT NULL DEFAULT TRUE,
    price_hike_enabled BOOLEAN NOT NULL DEFAULT FALSE, price_hike_step_sales INT,
    price_hike_amount DECIMAL(10,2), price_hike_cap DECIMAL(10,2),
    lucky_wheel_enabled BOOLEAN NOT NULL DEFAULT FALSE, lucky_wheel_id BIGINT,
    deleted INT DEFAULT 0, created_at TIMESTAMP, updated_at TIMESTAMP
);
CREATE TABLE product_sku (product_id BIGINT, price DECIMAL(10,2), enabled BOOLEAN, available_stock INT);
CREATE TABLE `order` (id BIGINT PRIMARY KEY, product_id BIGINT, user_id BIGINT, amount DECIMAL(10,2), status VARCHAR(20));
CREATE TABLE payment (order_id BIGINT, user_id BIGINT, amount DECIMAL(10,2), biz_type VARCHAR(20),
  paid_at TIMESTAMP, status VARCHAR(20), refund_amount DECIMAL(10,2), refund_reason VARCHAR(255));
