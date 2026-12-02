package com.delta.marketing.service;

import com.delta.marketing.dto.GrabRiskDto.EventType;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;

@Service
@RequiredArgsConstructor
public class GrabRiskEventWriter {
    private final JdbcTemplate jdbc;

    static LocalDateTime now() {
        return LocalDateTime.now(ZoneId.of("Asia/Shanghai")).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    }

    /** One independent statement on the tenant's worker connection, never in the order transaction. */
    public void record(long player, long order, EventType type, LocalDateTime occurred) {
        jdbc.update("""
                INSERT INTO grab_risk_event(player_id,order_id,event_type,occurred_at,whitelist_hit)
                SELECT ?,?,?,?,CASE WHEN EXISTS(
                  SELECT 1 FROM grab_risk_whitelist WHERE player_id=? AND starts_at<=? AND expires_at>?
                    AND (closed_at IS NULL OR closed_at>?)
                ) THEN 1 ELSE 0 END
                """, player, order, type.name(), occurred, player, occurred, occurred, occurred);
    }
}
