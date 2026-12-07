-- Account-closure integration only. The shared reward fixture is also used by suites
-- that install their own settlement, complaints and payout account tables.
ALTER TABLE player ADD COLUMN bio VARCHAR(255) DEFAULT NULL;
ALTER TABLE player ADD COLUMN public_show_reviews TINYINT NOT NULL DEFAULT 1;
ALTER TABLE player ADD COLUMN public_show_follows TINYINT NOT NULL DEFAULT 1;
ALTER TABLE `user` ADD COLUMN bio VARCHAR(255) DEFAULT NULL;
ALTER TABLE `user` ADD COLUMN public_show_reviews TINYINT NOT NULL DEFAULT 1;
ALTER TABLE `user` ADD COLUMN public_show_follows TINYINT NOT NULL DEFAULT 1;
ALTER TABLE complaint ADD COLUMN user_id BIGINT;
CREATE TABLE player_deposit_refund(id BIGINT AUTO_INCREMENT PRIMARY KEY, player_id BIGINT NOT NULL, status VARCHAR(20) NOT NULL);
CREATE TABLE wechat_official_binding(user_type VARCHAR(16) NOT NULL, user_id BIGINT NOT NULL, openid VARCHAR(128) NOT NULL, PRIMARY KEY(user_type, user_id));
CREATE TABLE wechat_login_identity(id BIGINT AUTO_INCREMENT PRIMARY KEY, app_id VARCHAR(64) NOT NULL, user_id BIGINT NOT NULL, openid VARCHAR(128) NOT NULL, legacy_phone_guard CHAR(64),unionid VARCHAR(128) DEFAULT NULL);
CREATE TABLE wechat_notice_recipient(user_type VARCHAR(16) NOT NULL, user_id BIGINT NOT NULL, openid VARCHAR(128) DEFAULT '', PRIMARY KEY(user_type, user_id));
CREATE TABLE wechat_role_notice_recipient(user_type VARCHAR(16) NOT NULL, user_id BIGINT NOT NULL, openid VARCHAR(128) DEFAULT '', PRIMARY KEY(user_type, user_id));
CREATE TABLE user_profile_review(id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id BIGINT NOT NULL, status VARCHAR(20) NOT NULL DEFAULT 'PENDING', updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE user_game_info(id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id BIGINT NOT NULL, game_account VARCHAR(128));
CREATE TABLE player_account(id BIGINT AUTO_INCREMENT PRIMARY KEY, player_id BIGINT NOT NULL, account_no VARCHAR(128));
CREATE TABLE player_homepage_revision(id VARCHAR(36) PRIMARY KEY, player_id BIGINT NOT NULL, payload TEXT, status VARCHAR(20));
CREATE TABLE invite_code(user_id BIGINT PRIMARY KEY, code VARCHAR(16) NOT NULL UNIQUE, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE invite_relation(id BIGINT AUTO_INCREMENT PRIMARY KEY, inviter_id BIGINT NOT NULL, invitee_id BIGINT NOT NULL UNIQUE, code VARCHAR(16) DEFAULT '', status VARCHAR(16) NOT NULL DEFAULT 'PENDING', created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE invite_reward_debt(id BIGINT AUTO_INCREMENT PRIMARY KEY, reward_id BIGINT NOT NULL UNIQUE, inviter_id BIGINT NOT NULL, amount DECIMAL(12,2) NOT NULL, status VARCHAR(16) NOT NULL DEFAULT 'PENDING', created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, recovered_at TIMESTAMP NULL);
