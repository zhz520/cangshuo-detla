-- Disposable canonical MySQL catalog only. These are pre-business states, not simulated transitions.
CREATE TABLE lifecycle_qa_case (method VARCHAR(100) PRIMARY KEY) ENGINE=InnoDB;
-- Read only this catalog's exact waiter -> holder edge on the order's PRIMARY record.
-- The application gets EXECUTE on this count, never raw performance_schema rows or PROCESS.
CREATE FUNCTION lifecycle_qa_wait_count(holder_id BIGINT, waiter_id BIGINT, order_key BIGINT)
RETURNS BIGINT READS SQL DATA SQL SECURITY DEFINER
RETURN (SELECT COUNT(*) FROM performance_schema.data_lock_waits AS w
    JOIN performance_schema.data_locks AS req ON req.ENGINE=w.ENGINE AND req.ENGINE_LOCK_ID=w.REQUESTING_ENGINE_LOCK_ID
    JOIN performance_schema.threads AS h ON h.THREAD_ID=w.BLOCKING_THREAD_ID
    JOIN performance_schema.threads AS t ON t.THREAD_ID=w.REQUESTING_THREAD_ID
    WHERE w.ENGINE='INNODB' AND h.PROCESSLIST_ID=holder_id AND t.PROCESSLIST_ID=waiter_id
      AND req.OBJECT_SCHEMA=DATABASE() AND req.OBJECT_NAME='order' AND req.INDEX_NAME='PRIMARY'
      AND req.LOCK_TYPE='RECORD' AND req.LOCK_STATUS='WAITING' AND req.LOCK_DATA=CAST(order_key AS CHAR));
INSERT INTO staff_role(code,name,permissions) VALUES ('LIFECYCLE_QA','Fixture reviewer','["order.refund"]');
INSERT INTO staff_role_member(admin_id,role_code) VALUES (9100,'LIFECYCLE_QA');
INSERT INTO `user`(id,openid,nickname) VALUES(9101,'lifecycle-qa-buyer','Fixture buyer');
INSERT INTO wallet(id,user_id,balance) VALUES(9101,9101,0);
INSERT INTO player(id,openid,nickname,status,is_online,grab_captcha_override) VALUES
(9111,'lifecycle-qa-a','Fixture A','ACTIVE',1,0),(9112,'lifecycle-qa-b','Fixture B','ACTIVE',1,0),
(9113,'lifecycle-qa-c','Fixture C','ACTIVE',1,0),(9114,'lifecycle-qa-d','Fixture D','ACTIVE',1,0),
(9115,'lifecycle-qa-e','Fixture E','ACTIVE',1,0);
INSERT INTO player_wallet(id,player_id) VALUES(9111,9111),(9112,9112),(9113,9113),(9114,9114),(9115,9115);
INSERT INTO product(id,category_id,name,price,status) VALUES(9120,1,'Fixture service',100,1);
INSERT INTO `order`(id,order_no,user_id,product_id,product_name,game_account,amount,commission_rate,status,player_id) VALUES
(9201,'LQA-1',9101,9120,'Fixture service','QA',100,0.2,'PAID',NULL),
(9202,'LQA-2',9101,9120,'Fixture service','QA',100,0.2,'PAID',NULL),
(9203,'LQA-3',9101,9120,'Fixture service','QA',100,0.2,'COMPLETED',9112),
(9204,'LQA-4',9101,9120,'Fixture service','QA',100,0.2,'COMPLETED',9113),
(9205,'LQA-5',9101,9120,'Fixture service','QA',100,0.2,'CONFIRMED',9114),
(9206,'LQA-6',9101,9120,'Fixture service','QA',100,0.2,'DISPUTED',9115);
UPDATE `order` SET confirm_time=NOW() WHERE id=9205;
UPDATE `order` SET auto_confirm_deadline=NOW() - INTERVAL 1 HOUR WHERE id IN (9203,9204);
UPDATE `order` SET cs_id=9100 WHERE id=9206;
INSERT INTO complaint(id,order_id,user_id,player_id,type,content,status)
VALUES(9310,9206,9101,9115,'其他','Fixture complaint','PROCESSING');
INSERT INTO order_player(order_id,player_id,role,status,accepted_at)
SELECT id,player_id,'PRIMARY','ACCEPTED',NOW() FROM `order` WHERE id IN(9203,9204,9205,9206);
INSERT INTO payment(payment_no,order_id,user_id,biz_type,amount,pay_method,status,paid_at)
SELECT CONCAT('LP-',id),id,user_id,'ORDER',amount,'WECHAT','PAID',NOW() FROM `order` WHERE id BETWEEN 9201 AND 9206;
