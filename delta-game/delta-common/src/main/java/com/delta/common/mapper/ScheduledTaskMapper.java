package com.delta.common.mapper;

import com.delta.common.order.OrderLifecycleGuard;
import org.apache.ibatis.annotations.*;

import java.util.List;
import java.util.Map;

/**
 * 定时任务Mapper
 */
@Mapper
public interface ScheduledTaskMapper {

    String NO_CLAIM = " AND COALESCE(o.settled,0)=0 "
            + "AND NOT EXISTS (SELECT 1 FROM refund_request r WHERE r.order_id=o.id AND r." + OrderLifecycleGuard.BLOCKING_REFUND + ") "
            + "AND NOT EXISTS (SELECT 1 FROM complaint c WHERE c.order_id=o.id AND c." + OrderLifecycleGuard.OPEN_COMPLAINT + ") ";

    // ========== OrderAutoAssignTask ==========

    @Select("SELECT id, required_player_count, requested_player_level_id FROM `order` o WHERE status = 'PAID' " +
            "AND player_id IS NULL AND designated_player_id IS NULL " +
            "AND NOT " + OrderLifecycleGuard.PREMIUM_WITHOUT_LEVEL + " " +
            "AND created_at < DATE_SUB(NOW(), INTERVAL 10 MINUTE)" + NO_CLAIM + " ORDER BY o.id LIMIT 20")
    List<Map<String, Object>> selectUnassignedOrders();

    @Select("SELECT config_value FROM sys_config WHERE config_key = #{key}")
    String selectConfigValue(@Param("key") String key);

    @Update("UPDATE `order` SET player_id = #{playerId}, assign_time = NOW(), " +
            "status = 'ASSIGNED', updated_at = NOW() WHERE id = #{orderId} AND status = 'PAID' AND player_id IS NULL " +
            "AND designated_player_id IS NULL AND NOT " + OrderLifecycleGuard.PREMIUM_WITHOUT_LEVEL + " " +
            "AND (requested_player_level_id IS NULL OR requested_player_level_id=(SELECT level FROM player WHERE id=#{playerId}))")
    int assignOrderToPlayer(@Param("orderId") Long orderId, @Param("playerId") Long playerId);

    // ========== OrderAutoCancelTask ==========

    @Select("SELECT id FROM `order` WHERE status = 'PENDING_PAYMENT' AND pay_deadline <= NOW()")
    List<Long> selectExpiredPendingOrderIds();

    @Update("UPDATE `order` SET status = 'CANCELLED', updated_at = NOW() WHERE id = #{orderId} AND status = 'PENDING_PAYMENT' AND pay_deadline <= NOW()")
    int cancelSingleExpiredOrder(@Param("orderId") Long orderId);

    @Update("UPDATE user_coupon SET status=CASE WHEN expires_at<=CURRENT_TIMESTAMP THEN 'EXPIRED' ELSE 'AVAILABLE' END," +
            "used_order_id=NULL WHERE used_order_id=#{orderId} AND status='LOCKED'")
    int releaseCouponForCancelledOrder(@Param("orderId") Long orderId);

    // ========== OrderAutoCompleteTask ==========

    @Select("SELECT o.id FROM `order` o WHERE o.status='COMPLETED' AND o.player_id IS NOT NULL "
            + "AND o.auto_confirm_deadline < NOW()" + NO_CLAIM)
    List<Long> selectAutoConfirmOrderIds();

    @Update("UPDATE `order` SET status='CONFIRMED',confirm_time=NOW(),updated_at=NOW() "
            + "WHERE id=#{orderId} AND status='COMPLETED' AND player_id IS NOT NULL AND auto_confirm_deadline < NOW()")
    int confirmExpiredOrder(@Param("orderId") Long orderId);

    @Select("SELECT user_id,player_id FROM `order` WHERE id=#{orderId}")
    Map<String,Object> selectOrderRecipients(@Param("orderId") Long orderId);

    // ========== TeammateInviteTimeoutTask ==========

    @Select("SELECT DISTINCT o.id FROM `order` o JOIN order_player op ON op.order_id=o.id "
            + "WHERE o.status IN ('ACCEPTED','WAITING_TEAMMATE','IN_PROGRESS') AND op.role='TEAMMATE' "
            + "AND op.status='INVITED' AND op.invite_deadline <= NOW()" + NO_CLAIM)
    List<Long> selectExpiredInviteOrderIds();

    @Update("UPDATE order_player SET status='EXPIRED',rejected_at=NOW() WHERE order_id=#{orderId} "
            + "AND role='TEAMMATE' AND status='INVITED' AND invite_deadline <= NOW()")
    int expireTeammateInvites(@Param("orderId") Long orderId);

    // ========== TeammateTimeoutTask ==========

    @Select("SELECT o.id FROM `order` o WHERE o.status='WAITING_TEAMMATE' AND o.teammate_deadline < NOW()" + NO_CLAIM)
    List<Long> selectTeammateTimeoutOrderIds();

    @Update("UPDATE `order` SET status='PAID',player_id=NULL,designated_player_id=NULL,assign_time=NULL,accept_time=NULL,teammate_deadline=NULL,updated_at=NOW() "
            + "WHERE id=#{orderId} AND status='WAITING_TEAMMATE' AND teammate_deadline < NOW()")
    int releaseTeammateTimeoutOrder(@Param("orderId") Long orderId);

    @Update("UPDATE order_player SET status = 'RELEASED' WHERE order_id = #{orderId} AND role IN ('PRIMARY','TEAMMATE') AND status IN ('ACCEPTED','INVITED')")
    int releaseOrderPlayers(@Param("orderId") Long orderId);

    // ========== 公共：插入 order_progress ==========

    @Insert("INSERT INTO order_progress(order_id, type, from_status, to_status, operator_type, content, created_at) " +
            "VALUES(#{orderId}, 'STATUS_CHANGE', #{fromStatus}, #{toStatus}, 'SYSTEM', #{content}, NOW())")
    int insertOrderProgress(@Param("orderId") Long orderId, @Param("fromStatus") String fromStatus,
                            @Param("toStatus") String toStatus, @Param("content") String content);

    // ========== 公共：插入 system_notification ==========

    @Insert("INSERT INTO system_notification(receiver_type, receiver_id, title, content, biz_type, related_id, is_read, created_at) " +
            "VALUES(#{receiverType}, #{receiverId}, #{title}, #{content}, #{bizType}, #{relatedId}, 0, NOW())")
    int insertSystemNotification(@Param("receiverType") String receiverType, @Param("receiverId") Long receiverId,
                                 @Param("title") String title, @Param("content") String content,
                                 @Param("bizType") String bizType, @Param("relatedId") Long relatedId);

    // ========== WithdrawNotifyTask ==========

    @Select("SELECT id, player_id, amount FROM withdraw WHERE status = 'PENDING' AND created_at < DATE_SUB(NOW(), INTERVAL 24 HOUR)")
    List<Map<String, Object>> selectPendingWithdraws24h();

    @Insert("INSERT INTO system_notification(receiver_type, receiver_id, title, content, biz_type, related_id, is_read, created_at) " +
            "VALUES('CS', 0, '提现待审核提醒', CONCAT('提现申请#', #{withdrawId}, '超过24小时未处理'), 'WITHDRAW_REMIND', #{withdrawId}, 0, NOW())")
    int notifyAdminsWithdraw(@Param("withdrawId") Long withdrawId);

    // ========== StatisticsTask ==========

    @Insert("INSERT INTO statistics_daily (stat_date,new_user_count,active_user_count,new_order_count," +
            "completed_order_count,cancelled_order_count,total_amount,platform_income,player_income," +
            "new_player_count,active_player_count,new_complaint_count,avg_order_amount,created_at) " +
            "SELECT DATE_SUB(CURDATE(), INTERVAL 1 DAY), " +
            "(SELECT COUNT(*) FROM user WHERE is_guest=0 AND DATE(created_at)=DATE_SUB(CURDATE(), INTERVAL 1 DAY)), " +
            "(SELECT COUNT(DISTINCT user_id) FROM `order` WHERE DATE(created_at)=DATE_SUB(CURDATE(), INTERVAL 1 DAY)), " +
            "(SELECT COUNT(*) FROM `order` WHERE DATE(created_at)=DATE_SUB(CURDATE(), INTERVAL 1 DAY)), " +
            "(SELECT COUNT(*) FROM `order` WHERE status IN ('COMPLETED','CONFIRMED','REVIEWED') " +
            "AND DATE(complete_time)=DATE_SUB(CURDATE(), INTERVAL 1 DAY)), " +
            "(SELECT COUNT(*) FROM `order` WHERE status='CANCELLED' AND DATE(updated_at)=DATE_SUB(CURDATE(), INTERVAL 1 DAY)), " +
            "(SELECT COALESCE(SUM(GREATEST(p.amount-COALESCE(p.refund_amount,0),0)),0) " +
            "FROM payment p WHERE p.biz_type<>'PLAYER_REWARD' AND p.status IN ('PAID','REFUNDED') AND DATE(p.paid_at)=DATE_SUB(CURDATE(), INTERVAL 1 DAY)), " +
            "(SELECT COALESCE(SUM(GREATEST(p.amount-COALESCE(p.refund_amount,0),0)*COALESCE(o.commission_rate,0)),0) " +
            "FROM payment p JOIN `order` o ON o.id=p.order_id " +
            "WHERE p.biz_type='ORDER' AND p.status IN ('PAID','REFUNDED') AND DATE(p.paid_at)=DATE_SUB(CURDATE(), INTERVAL 1 DAY)), " +
            "(SELECT COALESCE(SUM(GREATEST(p.amount-COALESCE(p.refund_amount,0),0) * " +
            "(1-COALESCE(o.commission_rate,0))),0) FROM payment p JOIN `order` o ON o.id=p.order_id " +
            "WHERE p.biz_type='ORDER' AND p.status IN ('PAID','REFUNDED') AND DATE(p.paid_at)=DATE_SUB(CURDATE(), INTERVAL 1 DAY)), " +
            "(SELECT COUNT(*) FROM player WHERE DATE(created_at)=DATE_SUB(CURDATE(), INTERVAL 1 DAY)), " +
            "(SELECT COUNT(DISTINCT player_id) FROM `order` WHERE player_id IS NOT NULL " +
            "AND DATE(updated_at)=DATE_SUB(CURDATE(), INTERVAL 1 DAY)), " +
            "(SELECT COUNT(*) FROM complaint WHERE DATE(created_at)=DATE_SUB(CURDATE(), INTERVAL 1 DAY)), " +
            "(SELECT COALESCE(SUM(GREATEST(p.amount-COALESCE(p.refund_amount,0),0)) / NULLIF(COUNT(DISTINCT p.order_id),0),0) " +
            "FROM payment p WHERE p.biz_type<>'PLAYER_REWARD' AND p.status IN ('PAID','REFUNDED') AND DATE(p.paid_at)=DATE_SUB(CURDATE(), INTERVAL 1 DAY)), " +
            "NOW() ON DUPLICATE KEY UPDATE " +
            "new_user_count=VALUES(new_user_count),active_user_count=VALUES(active_user_count)," +
            "new_order_count=VALUES(new_order_count),completed_order_count=VALUES(completed_order_count)," +
            "cancelled_order_count=VALUES(cancelled_order_count),total_amount=VALUES(total_amount)," +
            "platform_income=VALUES(platform_income),player_income=VALUES(player_income)," +
            "new_player_count=VALUES(new_player_count),active_player_count=VALUES(active_player_count)," +
            "new_complaint_count=VALUES(new_complaint_count),avg_order_amount=VALUES(avg_order_amount)")
    int insertDailyStatistics();
}
