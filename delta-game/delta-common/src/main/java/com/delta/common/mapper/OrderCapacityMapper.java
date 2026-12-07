package com.delta.common.mapper;

import com.delta.common.domain.OrderCapacity;
import com.delta.common.order.OrderLifecycleGuard;
import org.apache.ibatis.annotations.*;
import java.util.List;

@Mapper
public interface OrderCapacityMapper {
    @Select("<script>SELECT p.id FROM player p WHERE p.id IN " +
            "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach> AND " +
            OrderCapacity.COUNT_FOR_PLAYER + " &gt;= #{limit}</script>")
    List<Long> full(@Param("ids") List<Long> ids, @Param("limit") int limit);

    @Select("SELECT p.id FROM player p JOIN player_level l ON l.id=p.level AND l.status=1 AND l.deleted=0 " +
            "WHERE p.status='ACTIVE' AND p.deleted=0 AND p.is_online=1 AND (p.frozen_until IS NULL OR p.frozen_until<NOW()) " +
            "AND NOT EXISTS (SELECT 1 FROM order_player m WHERE m.order_id=#{orderId} AND m.player_id=p.id " +
            "AND (m.status='ACCEPTED' OR (m.status='INVITED' AND (m.invite_deadline IS NULL OR m.invite_deadline>CURRENT_TIMESTAMP))"
            + " OR (m." + OrderLifecycleGuard.CLOSED_PRIMARY + "))) " +
            "AND (#{level} IS NULL OR p.level=#{level}) AND " + OrderCapacity.COUNT_FOR_PLAYER +
            " < #{limit} ORDER BY p.avg_rating DESC,p.id LIMIT 1")
    Long autoCandidate(@Param("orderId") Long orderId, @Param("limit") int limit, @Param("level") Integer level);

    @Select("SELECT id FROM `order` WHERE id=#{id} AND status='PAID' AND player_id IS NULL AND designated_player_id IS NULL FOR UPDATE")
    Long lockUnassigned(long id);
}
