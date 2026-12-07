package com.delta.common.job.task;

import com.delta.common.event.OrderConfirmedEvent;
import com.delta.common.mapper.ScheduledTaskMapper;
import org.apache.ibatis.session.Configuration;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.*;

class AutoConfirmIsolationTest {
    @Test void lateClaimsAndFailedListenersHaveNoDurableSideEffectsAndDoNotStopFollowingOrders() throws Exception {
        var db = new JdbcDataSource();
        db.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        var jdbc = new JdbcTemplate(db);
        jdbc.execute("CREATE TABLE `order`(id BIGINT PRIMARY KEY,user_id BIGINT,player_id BIGINT,status VARCHAR(24),"
                + "settled INT DEFAULT 0,auto_confirm_deadline TIMESTAMP,confirm_time TIMESTAMP,updated_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE refund_request(id BIGINT PRIMARY KEY,order_id BIGINT,status VARCHAR(24))");
        jdbc.execute("CREATE TABLE complaint(id BIGINT PRIMARY KEY,order_id BIGINT,status VARCHAR(24))");
        jdbc.execute("CREATE TABLE payment(order_id BIGINT,biz_type VARCHAR(24),status VARCHAR(24),refund_amount DECIMAL(12,2))");
        jdbc.execute("CREATE TABLE order_progress(order_id BIGINT,type VARCHAR,from_status VARCHAR,to_status VARCHAR,"
                + "operator_type VARCHAR,content VARCHAR,created_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE system_notification(receiver_type VARCHAR, receiver_id BIGINT,title VARCHAR,content VARCHAR,"
                + "biz_type VARCHAR,related_id BIGINT,is_read INT,created_at TIMESTAMP)");
        for (long id = 1; id <= 8; id++) {
            jdbc.update("INSERT INTO `order`(id,user_id,player_id,status,auto_confirm_deadline) VALUES(?,7,?,'COMPLETED',TIMESTAMP '2001-01-01 00:00:00')",
                    id, id == 7 ? null : 17L);
        }
        var config = new Configuration();
        config.addMapper(ScheduledTaskMapper.class);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(db);
        factory.setConfiguration(config);
        var actual = new SqlSessionTemplate(factory.getObject()).getMapper(ScheduledTaskMapper.class);
        jdbc.update("INSERT INTO refund_request VALUES(1,5,'FAILED')");
        jdbc.update("UPDATE `order` SET settled=1 WHERE id=6");
        jdbc.update("INSERT INTO complaint VALUES(1,4,'APPEALING')");
        assertThat(actual.selectAutoConfirmOrderIds()).containsExactlyInAnyOrder(1L, 2L, 3L, 8L);
        // Deterministically deliver an already-scanned list after a claim and a deadline change.
        jdbc.update("INSERT INTO complaint VALUES(2,1,'PENDING')");
        jdbc.update("UPDATE `order` SET auto_confirm_deadline=NULL WHERE id=4");
        jdbc.update("UPDATE complaint SET status='RESOLVED' WHERE id=1");
        jdbc.update("INSERT INTO payment(order_id,biz_type,status) VALUES(8,'ORDER','REFUND_FAILED')");
        var staleScan = mock(ScheduledTaskMapper.class, delegatesTo(actual));
        doReturn(List.of(1L, 2L, 4L, 7L, 8L, 3L)).when(staleScan).selectAutoConfirmOrderIds();
        var job = new OrderAutoCompleteTask(staleScan, event -> {
            long orderId = ((OrderConfirmedEvent)event).getOrderId();
            if (orderId == 2) throw new IllegalStateException("fixture: listener failed");
            assertThat(orderId).isEqualTo(3L);
        }, null, new ScheduledFulfillment(jdbc, new DataSourceTransactionManager(db)));
        job.executeForTenant();
        job.executeForTenant();
        assertThat(jdbc.queryForList("SELECT id FROM `order` WHERE confirm_time IS NOT NULL AND status='CONFIRMED'", Long.class))
                .containsExactly(3L);
        assertThat(jdbc.queryForList("SELECT order_id FROM order_progress", Long.class)).containsExactly(3L);
        assertThat(jdbc.queryForList("SELECT related_id FROM system_notification WHERE receiver_id=7", Long.class)).containsExactly(3L);
    }
}
