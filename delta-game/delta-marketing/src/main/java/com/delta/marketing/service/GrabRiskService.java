package com.delta.marketing.service;

import com.delta.common.exception.BusinessException;
import com.delta.marketing.dto.GrabRiskDto.*;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class GrabRiskService {
    private final JdbcTemplate jdbc;
    private final GrabRiskAccess access;
    private static final RowMapper<GrabRiskEvent> EVENT = (r, n) -> new GrabRiskEvent(r.getLong("id"), r.getLong("player_id"),
            r.getLong("order_id"), Mode.valueOf(r.getString("mode")), EventType.valueOf(r.getString("event_type")),
            r.getObject("occurred_at", LocalDateTime.class), Status.valueOf(r.getString("status")),
            r.getBoolean("whitelist_hit"), r.getObject("reviewed_by", Long.class), r.getObject("reviewed_at", LocalDateTime.class), r.getString("note"));
    private static final String RULE = "id,player_id,expires_at,reason,created_by,revoked_by,closed_at";
    private static RowMapper<GrabRiskWhitelist> rules(LocalDateTime now) {
        return (r,n) -> {
            var end = r.getObject("expires_at", LocalDateTime.class);
            var closed = r.getObject("closed_at", LocalDateTime.class);
            Long revoked = r.getObject("revoked_by", Long.class);
            return new GrabRiskWhitelist(r.getLong("id"), r.getLong("player_id"), end, r.getString("reason"),
                    closed == null && end.isAfter(now), r.getLong("created_by"), revoked, revoked == null ? null : closed);
        };
    }

    @Transactional(readOnly=true, isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public GrabRiskOverview overview() {
        access.require(false);
        // One event scan for all counts; repeatable read keeps active rules in the same snapshot.
        record Bucket(GrabRiskReasonCount reason, long open, long hits) {}
        var buckets = jdbc.query("""
                SELECT event_type,COUNT(*) AS n,COUNT(CASE WHEN status='OPEN' THEN 1 END),
                    COUNT(CASE WHEN whitelist_hit=1 THEN 1 END) FROM grab_risk_event
                GROUP BY event_type ORDER BY n DESC,event_type
                """, (r,n) -> new Bucket(new GrabRiskReasonCount(EventType.valueOf(r.getString(1)),r.getLong(2)),r.getLong(3),r.getLong(4)));
        long active = jdbc.queryForObject("SELECT COUNT(*) FROM grab_risk_whitelist WHERE closed_at IS NULL AND expires_at>?",
                Long.class, GrabRiskEventWriter.now());
        return new GrabRiskOverview(buckets.stream().mapToLong(b -> b.reason().count()).sum(), buckets.stream().mapToLong(Bucket::open).sum(),
                buckets.stream().mapToLong(Bucket::hits).sum(), active, buckets.stream().map(Bucket::reason).toList());
    }

    @Transactional(readOnly=true)
    public GrabRiskPage<GrabRiskEvent> events(int page, int size, Long playerId, Status status, EventType reason) {
        access.require(false);
        var args = new ArrayList<Object>();
        String from = " FROM grab_risk_event WHERE 1=1" + playerFilter(playerId,args);
        if (reason != null) { from += " AND event_type=?"; args.add(reason.name()); }
        if (status != null) { from += " AND status=?"; args.add(status.name()); }
        return page("id,player_id,order_id,mode,event_type,occurred_at,status,whitelist_hit,reviewed_by,reviewed_at,note",
                from, args, EVENT, page, size);
    }

    @Transactional(readOnly=true)
    public GrabRiskPage<GrabRiskWhitelist> whitelist(int page, int size, Long playerId, boolean includeRevoked) {
        access.require(false);
        var args = new ArrayList<Object>();
        String from = " FROM grab_risk_whitelist WHERE revision_of IS NULL" + (includeRevoked ? "" : " AND closed_at IS NULL")
                + playerFilter(playerId,args);
        return page(RULE, from, args, rules(GrabRiskEventWriter.now()), page, size);
    }

    private static String playerFilter(Long playerId, List<Object> args) {
        if (playerId == null) return "";
        if (playerId <= 0) throw new BusinessException(400, "打手编号无效");
        args.add(playerId);
        return " AND player_id=?";
    }

    private <T> GrabRiskPage<T> page(String columns, String from, List<Object> args, RowMapper<T> mapper, int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw new BusinessException(400, "分页参数无效");
        long total = jdbc.queryForObject("SELECT COUNT(*)"+from, Long.class, args.toArray());
        args.add(size); args.add(((long)page-1)*size);
        var rows = jdbc.query("SELECT "+columns+from+" ORDER BY id DESC LIMIT ? OFFSET ?", mapper, args.toArray());
        return new GrabRiskPage<>(rows, total, page, size);
    }

    // 只允许未复核事件写入结论，条件更新与审计同事务，重复提交不能覆盖第一次处理。
    @Transactional
    public void review(long id, GrabRiskReview input) {
        long actor = access.require(true);
        if (input == null || input.status() == null) throw new BusinessException(400, "请选择复核结论");
        String note = text(input.note());
        if (jdbc.update("UPDATE grab_risk_event SET status=?,reviewed_by=?,reviewed_at=?,note=? WHERE id=? AND status='OPEN'",
                input.status().name(), actor, GrabRiskEventWriter.now(), note, id) != 1)
            throw new BusinessException(409, "事件不存在或已处理");
        audit("REVIEW",actor,"grab_risk_event",id,input.status().name());
    }

    @Transactional
    public GrabRiskWhitelist create(GrabRiskCreate input) {
        long actor = access.require(true);
        if (input == null || input.playerId() == null || input.playerId() <= 0) throw new BusinessException(400,"打手编号无效");
        long player = input.playerId();
        var now = GrabRiskEventWriter.now();
        String reason = validateRule(input.expiresAt(), input.reason(), now);
        if (jdbc.queryForObject("SELECT COUNT(*) FROM player WHERE id=? AND deleted=0", Long.class, player) == 0)
            throw new BusinessException(404,"打手不存在");
        // Expired rows are not revocations. A unique open slot protects concurrent maintenance.
        jdbc.update("UPDATE grab_risk_whitelist SET closed_at=? WHERE open_player_id=? AND expires_at<=?", now,player,now);
        var key = new GeneratedKeyHolder();
        try {
            jdbc.update(c -> {
                var s = c.prepareStatement("INSERT INTO grab_risk_whitelist(player_id,starts_at,expires_at,reason,created_by)"
                        +" VALUES(?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS);
                s.setLong(1,player); s.setObject(2,now); s.setObject(3,input.expiresAt()); s.setString(4,reason); s.setLong(5,actor);
                return s;
            },key);
        } catch (DuplicateKeyException duplicate) { throw new BusinessException(409,"该打手已有生效白名单"); }
        long id = key.getKey().longValue();
        audit("CREATE",actor,"grab_risk_whitelist",id,"player="+player+";expiresAt="+input.expiresAt());
        return new GrabRiskWhitelist(id,player,input.expiresAt(),reason,true,actor,null,null);
    }

    @Transactional
    public GrabRiskWhitelist edit(long id, GrabRiskEdit input) {
        long actor = access.require(true);
        var current = lockCurrent(id);
        var now = GrabRiskEventWriter.now();
        if (input == null) throw new BusinessException(400,"白名单参数无效");
        String reason = validateRule(input.expiresAt(),input.reason(),now);
        // Keep the old interval for delayed observations; never repurpose the public id.
        jdbc.update("""
                INSERT INTO grab_risk_whitelist(player_id,starts_at,expires_at,reason,created_by,revision_of,closed_at)
                SELECT player_id,starts_at,expires_at,reason,created_by,id,? FROM grab_risk_whitelist WHERE id=?
                """,now,id);
        jdbc.update("UPDATE grab_risk_whitelist SET starts_at=?,expires_at=?,reason=? WHERE id=?",now,input.expiresAt(),reason,id);
        audit("UPDATE",actor,"grab_risk_whitelist",id,"player="+current.playerId()+";expiresAt="+input.expiresAt());
        return new GrabRiskWhitelist(id,current.playerId(),input.expiresAt(),reason,true,current.createdBy(),null,null);
    }

    @Transactional
    public void delete(long id) {
        long actor = access.require(true);
        var current = lockCurrent(id);
        jdbc.update("UPDATE grab_risk_whitelist SET closed_at=?,revoked_by=? WHERE id=?", GrabRiskEventWriter.now(),actor,id);
        audit("DELETE",actor,"grab_risk_whitelist",id,"player="+current.playerId());
    }

    private GrabRiskWhitelist lockCurrent(long id) {
        var rows = jdbc.query("SELECT "+RULE+" FROM grab_risk_whitelist WHERE id=? AND closed_at IS NULL FOR UPDATE",
                rules(GrabRiskEventWriter.now()),id);
        if (rows.isEmpty()) throw new BusinessException(404,"白名单不存在");
        return rows.get(0);
    }

    private static String validateRule(LocalDateTime expires, String reason, LocalDateTime now) {
        if (expires == null || !expires.isAfter(now) || expires.isAfter(now.plusDays(30)))
            throw new BusinessException(400,"有效期须在未来30天内");
        return text(reason);
    }

    private static String text(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > 240) throw new BusinessException(400,"请填写1至240字的说明");
        return raw.strip();
    }

    private void audit(String operation, long actor, String target, long id, String detail) {
        // Free-text reasons live on restricted records, never in general-purpose logs.
        jdbc.update("INSERT INTO operation_log(module,operation,operator_type,operator_id,target_type,target_id,detail) "
                +"VALUES('grab-risk',?,'ADMIN',?,?,?,?)",operation,actor,target,id,detail);
    }
}
