package com.delta.common.chat.service;

import com.alibaba.fastjson2.JSON;
import com.delta.common.chat.util.ChatParticipantId;
import com.delta.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalTime;
import java.time.ZoneId;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ChatHandoffService {
    private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher events;

    private record Room(long peer, long cs, long version, boolean active) {}
    public record Candidate(long id, String name, boolean online, LocalTime start, LocalTime end,
                            boolean onShift, int untilStart) {}
    public record Options(long version, List<Candidate> shortcuts, List<Candidate> online) {}
    public record Context(List<Long> orderIds, String note) {}
    public record Transferred(long sessionId, long previous, long recipient) {}

    private Room room(long id, Long actor, String role, boolean lock) {
        if (actor == null || !("ADMIN".equals(role) || "CS".equals(role)))
            throw new BusinessException(403, "仅工作人员可转接会话");
        var rows = jdbc.query("SELECT id1,id2,status,transfer_version FROM chat_session WHERE id=?" +
                (lock ? " FOR UPDATE" : ""), (r,i) -> new Room(r.getLong(1), r.getLong(2),
                r.getLong(4), "ACTIVE".equals(r.getString(3))), id);
        if (rows.isEmpty()) throw new BusinessException(404, "会话不存在");
        Room s = rows.get(0);
        if (!"ADMIN".equals(role) && s.cs != ChatParticipantId.encodeCs(actor))
            throw new BusinessException(403, "此会话不归当前客服");
        if (!ChatParticipantId.isCs(s.cs) || !(ChatParticipantId.isUser(s.peer) || ChatParticipantId.isPlayer(s.peer)))
            throw new BusinessException(400, "仅支持客服与客户或打手之间的会话");
        if (!s.active) throw new BusinessException(409, "会话已结束");
        return s;
    }

    static boolean onShift(LocalTime now, LocalTime start, LocalTime end) {
        if (start == null || end == null || start.equals(end)) return false;
        return start.isBefore(end) ? !now.isBefore(start) && now.isBefore(end)
                                   : !now.isBefore(start) || now.isBefore(end);
    }

    private List<Candidate> candidates(Room room, boolean orders, Long target, LocalTime now) {
        // Evaluate the recipient's existing grants; transferring ownership never grants a role.
        return jdbc.query("SELECT a.id,COALESCE(NULLIF(a.nickname,''),a.username),s.online,w.start_time,w.end_time,r.permissions " +
                "FROM admin a LEFT JOIN staff_shift s ON s.admin_id=a.id LEFT JOIN staff_shift_window w ON w.admin_id=a.id " +
                "LEFT JOIN staff_role_member m ON m.admin_id=a.id JOIN staff_role r ON r.code=COALESCE(m.role_code,'CS') AND r.enabled=1 " +
                "WHERE a.status=1 AND a.deleted=0 AND UPPER(a.role) IN ('CS','BOTH') AND a.id<>? " +
                (target == null ? "ORDER BY a.id" : "AND a.id=? FOR UPDATE"), rs -> {
            List<Candidate> result = new ArrayList<>();
            while (rs.next()) {
                var grants = JSON.parseArray(rs.getString(6), String.class);
                if (grants == null || !(grants.contains("*") || grants.contains("chat.manage") &&
                        (!orders || grants.containsAll(List.of("order.manage","order.read"))))) continue;
                var start = rs.getObject(4, LocalTime.class);
                var end = rs.getObject(5, LocalTime.class);
                int minutes = start == null ? -1 : Math.floorMod(start.toSecondOfDay()/60 - now.toSecondOfDay()/60,1440);
                result.add(new Candidate(rs.getLong(1),rs.getString(2),rs.getInt(3)==1,start,end,onShift(now,start,end),minutes));
            }
            return result;
        }, target == null ? new Object[]{ChatParticipantId.getRawId(room.cs)} : new Object[]{ChatParticipantId.getRawId(room.cs), target});
    }

    private List<Long> linked(long id) {
        return jdbc.queryForList("SELECT order_id FROM chat_session_order WHERE session_id=? ORDER BY order_id",Long.class,id);
    }

    @Transactional(readOnly = true)
    public Options options(long id, Long actor, String role) {
        Room s = room(id,actor,role,false);
        var rows = candidates(s,!linked(id).isEmpty(),null,LocalTime.now(ZoneId.of("Asia/Shanghai")));
        int next = rows.stream().filter(c -> !c.onShift && c.untilStart >= 0)
                .mapToInt(Candidate::untilStart).min().orElse(-1);
        var shortcuts = rows.stream().filter(c -> c.onShift || next >= 0 && c.untilStart == next)
                .sorted(Comparator.comparing(Candidate::onShift).reversed().thenComparingLong(Candidate::id)).toList();
        return new Options(s.version,shortcuts,rows.stream().filter(Candidate::online).toList());
    }

    @Transactional(readOnly = true)
    public Context context(long id, Long actor, String role) {
        Room s = room(id,actor,role,false);
        var ids = jdbc.queryForList("SELECT o.id FROM chat_session_order l JOIN `order` o ON o.id=l.order_id " +
                "WHERE l.session_id=? AND o.user_id=? AND (o.cs_id=? OR o.cs_id IS NULL) ORDER BY o.id DESC",
                Long.class,id,ChatParticipantId.isUser(s.peer) ? ChatParticipantId.getRawId(s.peer) : -1,ChatParticipantId.getRawId(s.cs));
        var notes = jdbc.queryForList("SELECT note FROM chat_session_handoff WHERE session_id=? AND transfer_version=?",
                String.class,id,s.version);
        return new Context(ids, notes.isEmpty() ? "" : notes.get(0));
    }

    /** 锁定会话后核对交接版本、接手权限和在线状态；会话、关联订单及交接记录在同一事务更新。 */
    @Transactional
    public long transfer(long id, Long actor, String role, Long target, Long version, String rawNote) {
        Room s = room(id,actor,role,true);
        if (version == null || version != s.version) throw new BusinessException(409,"会话归属已变化，请重新打开转接窗口");
        long previous = ChatParticipantId.getRawId(s.cs);
        String note = rawNote == null ? "" : rawNote.strip();
        if (target == null || target <= 0 || target >= 1_000_000_000L || target == previous || note.length() > 500)
            throw new BusinessException(400,"接手客服或交接备注无效");
        var orders = linked(id);
        if (candidates(s,!orders.isEmpty(),target,LocalTime.now(ZoneId.of("Asia/Shanghai"))).stream().noneMatch(Candidate::online))
            throw new BusinessException(409,"接手客服已下班、停用或缺少处理权限");
        try {
            jdbc.update("UPDATE chat_session SET id2=?,transfer_version=transfer_version+1,last_message_at=CURRENT_TIMESTAMP WHERE id=?",
                    ChatParticipantId.encodeCs(target),id);
        } catch (DuplicateKeyException collision) {
            throw new BusinessException(409,"接手客服与该客户已有进行中的会话，请先结束已有会话");
        }
        for (long order : orders) {
            var owners = jdbc.queryForList("SELECT cs_id FROM `order` WHERE id=? AND user_id=? FOR UPDATE",
                    Long.class,order,ChatParticipantId.isUser(s.peer) ? ChatParticipantId.getRawId(s.peer) : -1);
            if (owners.isEmpty() || owners.get(0)!=null && owners.get(0)!=previous && !target.equals(owners.get(0)))
                throw new BusinessException(409,"关联订单归属已变化，未转接会话");
            jdbc.update("UPDATE `order` SET cs_id=? WHERE id=?",target,order);
        }
        jdbc.update("INSERT INTO chat_session_handoff(session_id,transfer_version,from_cs,to_cs,note) VALUES (?,?,?,?,?)",
                id,s.version+1,previous,target,note);
        jdbc.update("INSERT INTO chat_message(session_id,sender_type,type,content,is_read) VALUES (?,'SYSTEM','TEXT','会话已转接，由接手客服继续服务',0)",id);
        jdbc.update("INSERT INTO operation_log(module,operation,operator_type,operator_id,target_type,target_id,detail) " +
                "VALUES ('chat','转接会话',?,?,'CHAT_SESSION',?,?)",role,actor,id,
                "from="+previous+";to="+target+";version="+(s.version+1)+";orders="+orders.size());
        events.publishEvent(new Transferred(id,previous,target));
        return s.version+1;
    }
}
