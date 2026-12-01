package com.delta.common.chat.service;

import com.alibaba.fastjson2.JSON;
import com.delta.common.chat.domain.entity.ChatMessage;
import com.delta.common.chat.domain.entity.ChatSession;
import com.delta.common.chat.util.ChatParticipantId;
import com.delta.common.membership.CustomerMembership;
import com.delta.common.membership.CustomerMembershipQuery;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Projects membership only for the customer on the other side of an authorized conversation. */
@Service
public class ChatMembershipViews {
    private static final String PLAYER_ORDER_SCOPE = """
             AND (o.player_id=:viewer OR EXISTS (
                SELECT 1 FROM order_player op WHERE op.order_id=o.id AND op.player_id=:viewer
                AND op.role='TEAMMATE' AND op.status='ACCEPTED'))
            """;
    private final CustomerMembershipQuery memberships;
    private final NamedParameterJdbcTemplate jdbc;

    public ChatMembershipViews(CustomerMembershipQuery memberships, JdbcTemplate jdbc) {
        this.memberships = memberships;
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    public void enrichSessions(List<ChatSession> sessions, long viewer) {
        enrichSessions(sessions, viewer, true);
    }

    public void enrichSessions(List<ChatSession> sessions, long viewer, boolean realViewer) {
        Map<ChatSession, Long> customers = new java.util.IdentityHashMap<>();
        for (ChatSession session : sessions) {
            session.setTargetUserId(null);
            session.setCustomerMembership(null);
            Long id = customerId(session, viewer);
            if (realViewer && id != null) customers.put(session, id);
        }
        boolean player = ChatParticipantId.isPlayer(viewer);
        // A direct chat can be created without an order. Only established order participants
        // may link an identified buyer to a tier; the hall badge deliberately has no identity.
        if (player && !customers.isEmpty()) {
            var allowed = new java.util.HashSet<>(jdbc.queryForList(
                    "SELECT DISTINCT o.user_id FROM `order` o WHERE o.deleted=0 AND o.user_id IN (:customers)"
                            + " AND o.status IN ('ACCEPTED','WAITING_TEAMMATE','IN_PROGRESS','COMPLETED','CONFIRMED','REVIEWED','DISPUTED','ARBITRATED')"
                            + PLAYER_ORDER_SCOPE,
                    Map.of("customers", customers.values().stream().distinct().toList(),
                            "viewer", ChatParticipantId.getRawId(viewer)), Long.class));
            customers.values().removeIf(id -> !allowed.contains(id));
        }
        var active = memberships.activeCustomerIds(customers.values());
        customers.values().removeIf(id -> !active.contains(id));
        var tiers = memberships.find(customers.values());
        customers.forEach((session, customer) -> {
            CustomerMembership tier = tiers.get(customer);
            session.setTargetUserId(customer.toString());
            if (tier != null)
                session.setCustomerMembership(ChatParticipantId.isCs(viewer) ? tier : tier.forPlayer());
        });
    }

    public void enrichCards(List<ChatMessage> messages, ChatSession session, long viewer, boolean admin) {
        if (!ChatParticipantId.isPlayer(viewer) && !ChatParticipantId.isCs(viewer)) return;
        Long customer = customerId(session, viewer);
        if (customer == null) return;
        Map<ChatMessage, Long> cards = new java.util.IdentityHashMap<>();
        for (ChatMessage message : messages) {
            Long orderId = orderCardId(message);
            if (orderId != null) cards.put(message, orderId);
        }
        if (cards.isEmpty()) return;
        CustomerMembership tier = memberships.find(List.of(customer)).get(customer);
        if (tier == null) return;

        boolean player = ChatParticipantId.isPlayer(viewer);
        String scope = player ? PLAYER_ORDER_SCOPE : admin ? "" : " AND (o.cs_id IS NULL OR o.cs_id=:viewer)";
        // Card payloads are user input. Resolve all IDs in one query against the authorized customer
        // and the viewer's order scope; never reuse the session badge on an unrelated card.
        var visible = jdbc.queryForList(
                "SELECT o.id FROM `order` o WHERE o.deleted=0 AND o.user_id=:customer AND o.id IN (:orders)" + scope,
                Map.of("customer", customer, "viewer", ChatParticipantId.getRawId(viewer),
                        "orders", cards.values().stream().distinct().toList()), Long.class);
        var allowed = new java.util.HashSet<>(visible);
        var badge = player ? tier.forPlayer() : tier;
        cards.forEach((message, orderId) -> {
            if (allowed.contains(orderId)) message.setCustomerMembership(badge);
        });
    }

    private static Long customerId(ChatSession session, long viewer) {
        Long target = Long.valueOf(viewer).equals(session.getId1()) ? session.getId2()
                : Long.valueOf(viewer).equals(session.getId2()) ? session.getId1() : null;
        return target != null && ChatParticipantId.isUser(target) ? ChatParticipantId.getRawId(target) : null;
    }

    private static Long orderCardId(ChatMessage message) {
        if (!"ORDER".equals(message.getType()) || message.getContent() == null) return null;
        try {
            var card = JSON.parseObject(message.getContent());
            String id = card == null ? null : card.getString("id");
            return id != null && id.matches("[1-9][0-9]{0,18}") ? Long.valueOf(id) : null;
        } catch (RuntimeException invalidCard) {
            return null;
        }
    }
}
