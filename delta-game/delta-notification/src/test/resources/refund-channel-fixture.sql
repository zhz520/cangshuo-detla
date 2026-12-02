DROP TABLE IF EXISTS complaint,order_settlement_refund,`transaction`,wechat_notice_queue,sms_notice_queue,refund_request_audit,refund_request,payment,order_player,staff_shift,admin,player,`user`,`order`;
CREATE TABLE `order` (id BIGINT PRIMARY KEY,order_no VARCHAR(32),user_id BIGINT,player_id BIGINT,designated_player_id BIGINT,
 cs_id BIGINT,amount DECIMAL(12,2),product_name VARCHAR(32),status VARCHAR(32),updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE `user` (id BIGINT PRIMARY KEY,nickname VARCHAR(32),phone VARCHAR(32),deleted INT DEFAULT 0);
CREATE TABLE player (id BIGINT PRIMARY KEY,nickname VARCHAR(32),phone VARCHAR(32),deleted INT DEFAULT 0);
CREATE TABLE complaint(id BIGINT PRIMARY KEY,order_id BIGINT,status VARCHAR(32));
CREATE TABLE order_settlement_refund(order_id BIGINT PRIMARY KEY,refund_amount DECIMAL(12,2));
CREATE TABLE `transaction`(id BIGINT PRIMARY KEY,related_order_id BIGINT,related_payment_id BIGINT,type VARCHAR(32),user_type VARCHAR(16));
CREATE TABLE order_player(order_id BIGINT,player_id BIGINT,status VARCHAR(20),invite_deadline TIMESTAMP NULL);
CREATE TABLE admin(id BIGINT PRIMARY KEY,role VARCHAR(16),phone VARCHAR(32),status INT,deleted INT DEFAULT 0);
CREATE TABLE staff_shift(admin_id BIGINT PRIMARY KEY,online INT);
CREATE TABLE payment(id BIGINT PRIMARY KEY,order_id BIGINT,user_id BIGINT,biz_type VARCHAR(20),pay_method VARCHAR(20),
 amount DECIMAL(12,2),status VARCHAR(32),refund_no VARCHAR(50),refund_amount DECIMAL(12,2),refund_time TIMESTAMP NULL);
CREATE TABLE refund_request(id BIGINT AUTO_INCREMENT PRIMARY KEY,refund_no VARCHAR(40) NOT NULL UNIQUE,order_id BIGINT NOT NULL,
 order_no VARCHAR(32),user_id BIGINT,payment_id BIGINT,payment_method VARCHAR(20),amount DECIMAL(12,2),reason VARCHAR(500),
 status VARCHAR(32),order_status_before VARCHAR(32),requester_type VARCHAR(16),requester_id BIGINT,client_request_id VARCHAR(64),
 cs_reviewer_id BIGINT,cs_recommendation VARCHAR(16),cs_note VARCHAR(500),admin_id BIGINT,admin_decision VARCHAR(16),admin_note VARCHAR(500),
 source_type VARCHAR(32),source_id BIGINT,channel_refund_no VARCHAR(64),last_error VARCHAR(500),active_order_id BIGINT UNIQUE,
 submitted_at TIMESTAMP NULL,cs_reviewed_at TIMESTAMP NULL,admin_decided_at TIMESTAMP NULL,processing_at TIMESTAMP NULL,
 completed_at TIMESTAMP NULL,created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE refund_request_audit(id BIGINT AUTO_INCREMENT PRIMARY KEY,refund_request_id BIGINT,action VARCHAR(40),from_status VARCHAR(32),
 to_status VARCHAR(32),operator_type VARCHAR(16),operator_id BIGINT,note VARCHAR(500));
CREATE TABLE wechat_notice_queue(id VARCHAR(40) PRIMARY KEY,dedupe_key VARCHAR(80) NOT NULL UNIQUE,event_type VARCHAR(40),user_type VARCHAR(16),
 user_id BIGINT,order_id BIGINT,refund_request_id BIGINT,message VARCHAR(1000),status VARCHAR(32),attempts INT DEFAULT 0,last_error VARCHAR(64),
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,next_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP);
CREATE TABLE sms_notice_queue(id VARCHAR(40) PRIMARY KEY,dedupe_key VARCHAR(80) NOT NULL UNIQUE,delivery_key VARCHAR(40),event_type VARCHAR(40),
 event_group VARCHAR(32),user_type VARCHAR(16),user_id BIGINT,order_id BIGINT,refund_request_id BIGINT,phone VARCHAR(32),message VARCHAR(1000),
 status VARCHAR(32),attempts INT DEFAULT 0,last_error VARCHAR(64),sent_at TIMESTAMP NULL,created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,next_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP);
INSERT INTO `user` VALUES(7,'客户','qa-user',0);
INSERT INTO player VALUES(10,'主打手','qa-player',0);
INSERT INTO admin VALUES(1,'ADMIN','qa-admin',1,0),(2,'CS','qa-cs',1,0),(3,'CS','qa-other',1,0);
INSERT INTO staff_shift VALUES(2,1),(3,1);
INSERT INTO `order`(id,order_no,user_id,player_id,cs_id,amount,product_name,status) VALUES(100,'QA100',7,10,2,68,'测试商品','ACCEPTED');
INSERT INTO order_player(order_id,player_id,status) VALUES(100,10,'ACCEPTED');
INSERT INTO payment(id,order_id,user_id,biz_type,pay_method,amount,status) VALUES(90,100,7,'ORDER','WECHAT',68,'PAID');
