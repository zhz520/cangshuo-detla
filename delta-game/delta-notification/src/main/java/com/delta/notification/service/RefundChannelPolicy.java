package com.delta.notification.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Applies only to external channels, never to the refund audit or the in-app inbox. */
final class RefundChannelPolicy {
    private RefundChannelPolicy() {}
    private static final Map<String,Set<String>> AUDIENCE=Map.of(
            "REFUND_REQUESTED", Set.of("ADMIN","CS"),
            "REFUND_FAILED", Set.of("USER","ADMIN","CS"),
            "REFUND_ADMIN_REJECTED", Set.of("USER"),
            "REFUND_SUCCEEDED", Set.of("USER","PLAYER"));

    static boolean hasAudience(String event) { return AUDIENCE.containsKey(event); }

    // Keep refund idempotency evidence beyond the transient notification retention window.
    static final String SMS_REFUND_SQL = "(LEFT(event_type,7)='REFUND_' OR LEFT(event_type,12)='ORDER_REFUND'"
            + " OR event_type IN ('ORDER_CANCEL_REFUND','COMPLAINT_REFUND_PENDING'))";

    static boolean refund(String event) {
        return event != null && (event.startsWith("REFUND_") || event.startsWith("ORDER_REFUND")
                || event.equals("ORDER_CANCEL_REFUND") || event.equals("COMPLAINT_REFUND_PENDING"));
    }

    static boolean allows(String event, String role) {
        return !refund(event) || role != null && AUDIENCE.getOrDefault(event,Set.of()).contains(role);
    }

    static String key(boolean deposit, long request, String event, String role, long recipient) {
        String tuple = (deposit ? "deposit:" : "refund:") + request + "|" + event + "|" + role + "|" + recipient;
        try {
            String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(tuple.getBytes(StandardCharsets.UTF_8)));
            // No order FK for a deposit. This reserved prefix distinguishes new ID-keyed deposits from legacy hashes.
            return deposit ? "dp:"+hash.substring(3) : hash;
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    enum Channel {
        WECHAT("wechat_notice_queue"), SMS("sms_notice_queue");
        final String table;
        Channel(String table) { this.table = table; }
    }

    // An old PENDING/RETRY row is not permission to send. Fold uniquely attributable
    // historical rows onto the same unique key as fresh events, before claiming a send.
    static boolean prepare(JdbcTemplate db, Channel channel, Map<String,Object> row) {
        String event = String.valueOf(row.get("event_type")), role = String.valueOf(row.get("user_type"));
        if (!refund(event)) return true;
        Object id = row.get("id");
        if (!allows(event, role)) return expire(db, channel, id, "REFUND_ROLE_SUPPRESSED");
        // A legacy SMS with no reliable refund reference may already have reached this
        // recipient. Suppress the new candidate, never rewrite the historical evidence.
        if (channel == Channel.SMS) {
            String legacyEvent = switch (event) {
                case "REFUND_SUCCEEDED" -> "ORDER_REFUNDED";
                case "REFUND_FAILED" -> "ORDER_REFUND_FAILED";
                default -> event;
            };
            boolean deposit = row.get("order_id") == null;
            String scope = deposit ? "order_id IS NULL AND LEFT(dedupe_key,3)<>'dp:'" : "order_id=?";
            var args = new java.util.ArrayList<Object>(java.util.List.of(id, event, legacyEvent, role, row.get("user_id")));
            args.add(row.get("refund_request_id"));
            if (!deposit) args.add(row.get("order_id"));
            if (Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS (SELECT 1 FROM sms_notice_queue WHERE id<>?"
                    + " AND event_type IN (?,?) AND user_type=? AND user_id=? AND (refund_request_id IS NULL OR refund_request_id=?) AND " + scope
                    + " AND (status IN ('SENT','SENDING','DELIVERY_UNKNOWN') OR last_error IN ('SMS_SEND_FAILED','SMS_DELIVERY_UNKNOWN')))", Boolean.class, args.toArray())))
                return expire(db, channel, id, "REFUND_DUPLICATE");
        }
        if (row.get("order_id") == null) return String.valueOf(row.get("dedupe_key")).startsWith("dp:")
                || expire(db, channel, id, "REFUND_REFERENCE_UNRESOLVED");
        long order = ((Number)row.get("order_id")).longValue();
        Long request = row.get("refund_request_id") instanceof Number n ? n.longValue() : null;
        var matches = request == null
                ? db.queryForList("SELECT id FROM refund_request WHERE order_id=? LIMIT 2", Long.class, order)
                : db.queryForList("SELECT id FROM refund_request WHERE order_id=? AND id=?", Long.class, order, request);
        if (matches.size() != 1) return expire(db, channel, id, "REFUND_REFERENCE_UNRESOLVED");
        long resolved = matches.get(0), recipient = ((Number)row.get("user_id")).longValue();
        String canonical = key(false, resolved, event, role, recipient);
        // A pre-upgrade terminal/unknown send must not be resent on replay. Attribute a
        // reference-less row only if there is exactly one request for this order.
        if (Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS (SELECT 1 FROM " + channel.table
                        + " WHERE id<>? AND order_id=? AND event_type=? AND user_type=? AND user_id=?"
                        + " AND status IN ('SENT','SENDING','DELIVERY_UNKNOWN') AND (refund_request_id=? OR"
                        + " (refund_request_id IS NULL AND (SELECT COUNT(*) FROM refund_request WHERE order_id=?)=1)))",
                Boolean.class, id, order, event, role, recipient, resolved, order)))
            return expire(db, channel, id, "REFUND_DUPLICATE");
        if (request != null && canonical.equals(row.get("dedupe_key"))) return true;
        try {
            if (db.update("UPDATE " + channel.table + " SET refund_request_id=?,dedupe_key=? WHERE id=? AND status IN ('PENDING','RETRY')",
                    resolved, canonical, id) == 0) return false;
            row.put("refund_request_id", resolved);
            row.put("dedupe_key", canonical);
            return true;
        } catch (DuplicateKeyException duplicate) { return expire(db, channel, id, "REFUND_DUPLICATE"); }
    }

    private static boolean expire(JdbcTemplate db, Channel channel, Object id, String reason) {
        db.update("UPDATE " + channel.table + " SET status='EXPIRED',last_error=? WHERE id=? AND status IN ('PENDING','RETRY')", reason, id);
        return false;
    }
}
