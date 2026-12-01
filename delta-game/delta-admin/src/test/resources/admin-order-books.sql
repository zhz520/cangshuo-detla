-- Supplemental H2 fixture. Native MySQL runs use the canonical V009 schema instead.
CREATE TABLE admin(id BIGINT AUTO_INCREMENT PRIMARY KEY,username VARCHAR(64),password VARCHAR(128),nickname VARCHAR(64),role VARCHAR(20),status INT DEFAULT 1,deleted INT DEFAULT 0);
ALTER TABLE admin ADD (phone VARCHAR(20) DEFAULT '', lock_time TIMESTAMP, auth_version BIGINT NOT NULL DEFAULT 0);
CREATE TABLE staff_role(code VARCHAR(64) PRIMARY KEY,name VARCHAR(100),permissions TEXT NOT NULL,enabled INT DEFAULT 1);
CREATE TABLE staff_role_member(admin_id BIGINT PRIMARY KEY,role_code VARCHAR(64) NOT NULL);
DROP TABLE IF EXISTS payment;
CREATE TABLE payment(id BIGINT AUTO_INCREMENT PRIMARY KEY,payment_no VARCHAR(32),order_id BIGINT,user_id BIGINT,biz_type VARCHAR(20),amount DECIMAL(10,2),pay_method VARCHAR(32),status VARCHAR(20),paid_at TIMESTAMP,refund_amount DECIMAL(10,2),refund_no VARCHAR(32),refund_time TIMESTAMP);
DROP TABLE IF EXISTS refund_request;
CREATE TABLE refund_request(id BIGINT AUTO_INCREMENT PRIMARY KEY,refund_no VARCHAR(40),order_id BIGINT,order_no VARCHAR(32),user_id BIGINT,payment_id BIGINT,amount DECIMAL(12,2),reason VARCHAR(500),status VARCHAR(32),order_status_before VARCHAR(32),requester_type VARCHAR(16),requester_id BIGINT,completed_at TIMESTAMP,active_order_id BIGINT);
ALTER TABLE order_settlement_ledger ADD (amount DECIMAL(16,2),player_amount DECIMAL(16,2),club_amount DECIMAL(16,2),cs_amount DECIMAL(16,2));
CREATE TABLE player_income_settlement(order_id BIGINT,player_id BIGINT,amount DECIMAL(12,2),reversed_amount DECIMAL(12,2) DEFAULT 0,status VARCHAR(20),release_at TIMESTAMP,next_attempt_at TIMESTAMP);
CREATE TABLE order_settlement_refund(order_id BIGINT PRIMARY KEY,refund_amount DECIMAL(16,2));
CREATE TABLE invite_reward(id BIGINT PRIMARY KEY,order_id BIGINT,status VARCHAR(16));
CREATE TABLE invite_reward_debt(reward_id BIGINT,status VARCHAR(16));
CREATE TABLE complaint(order_id BIGINT,status VARCHAR(20));
CREATE TABLE product_sku(id BIGINT AUTO_INCREMENT PRIMARY KEY,product_id BIGINT,name VARCHAR(80),price DECIMAL(10,2),available_stock BIGINT,revision BIGINT DEFAULT 1,enabled BOOLEAN);
CREATE TABLE order_sku_hold(order_id BIGINT PRIMARY KEY,sku_id BIGINT,released_at TIMESTAMP);
CREATE TABLE user_coupon(id BIGINT PRIMARY KEY,used_order_id BIGINT,status VARCHAR(16),expires_at TIMESTAMP);
