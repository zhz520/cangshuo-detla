package com.delta.common.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.delta.common.chat.domain.entity.ChatMessage;
import com.delta.common.chat.domain.entity.ChatSession;
import com.delta.common.chat.mapper.ChatMessageMapper;
import com.delta.common.chat.mapper.ChatSessionMapper;
import com.delta.common.chat.util.ChatParticipantId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.dao.DuplicateKeyException;
import java.time.LocalDateTime;

/** 消息与已读写入都在锁定会话后检查参与关系；客服会话中的订单卡片还会校验并登记关联订单。 */
@Service
@RequiredArgsConstructor
public class ChatServiceImpl extends ServiceImpl<ChatSessionMapper, ChatSession> implements ChatSessionService {
    private final ChatMessageMapper chatMessageMapper;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    private ChatSession locked(long id) {
        return getOne(new LambdaQueryWrapper<ChatSession>().eq(ChatSession::getId,id).last("FOR UPDATE"));
    }

    /** 锁定并核对订单的客户和客服；相同会话与订单的关联可重复提交。 */
    private void linkOrder(ChatSession s, long order) {
        var owners = jdbc.queryForList("SELECT cs_id FROM `order` WHERE id=? AND user_id=? FOR UPDATE",
                Long.class,order,ChatParticipantId.getRawId(s.getId1()));
        if (owners.isEmpty()) throw new com.delta.common.exception.BusinessException(403,"只能关联该客户的订单");
        if (owners.get(0) != null && owners.get(0) != ChatParticipantId.getRawId(s.getId2()))
            throw new com.delta.common.exception.BusinessException(409,"该订单归属其他客服");
        jdbc.update("INSERT INTO chat_session_order(session_id,order_id) VALUES (?,?) ON DUPLICATE KEY UPDATE order_id=VALUES(order_id)",
                s.getId(),order);
    }

    @org.springframework.transaction.annotation.Transactional
    public ChatSession findOrCreateForOrder(long peer, long encodedCs, long order) {
        ChatSession s = locked(findOrCreate(peer,encodedCs).getId());
        com.delta.common.chat.util.ChatIdentity.requireMember(s,encodedCs);
        if (ChatParticipantId.isUser(peer)) linkOrder(s,order);
        return s;
    }

    /** A fresh customer-service shortcut must not silently send the customer back to
     * the previous handler. Leave unrelated product routes and explicit new orders alone. */
    public ChatSession findOrResumeSupport(long peer, long encodedCs) {
        var ids = jdbc.queryForList("SELECT s.id FROM chat_session s JOIN admin a ON s.id2=3000000000+a.id " +
                "WHERE s.id1=? AND s.status='ACTIVE' AND a.status=1 AND a.deleted=0 AND UPPER(a.role) IN ('CS','BOTH','ADMIN') " +
                "AND (s.id2=? OR EXISTS (SELECT 1 FROM chat_session_handoff h WHERE h.session_id=s.id AND h.from_cs=?)) " +
                "ORDER BY s.last_message_at DESC,s.id DESC LIMIT 1",Long.class,peer,encodedCs,ChatParticipantId.getRawId(encodedCs));
        if (!ids.isEmpty()) {
            var room=getById(ids.get(0));
            if (room!=null && "ACTIVE".equals(room.getStatus()) && Long.valueOf(peer).equals(room.getId1())) return room;
        }
        return findOrCreate(peer,encodedCs);
    }

    @Override
    public ChatSession findOrCreate(long encodedId1, long encodedId2) {
        long[] pair = ChatParticipantId.normalize(encodedId1, encodedId2);
        long id1 = pair[0];
        long id2 = pair[1];
        ChatSession s = getOne(new LambdaQueryWrapper<ChatSession>()
                .eq(ChatSession::getId1, id1)
                .eq(ChatSession::getId2, id2)
                .eq(ChatSession::getStatus, "ACTIVE"), false);
        if (s == null) {
            s = new ChatSession();
            s.setId1(id1);
            s.setId2(id2);
            s.setStatus("ACTIVE");
            try { save(s); }
            catch (DuplicateKeyException race) {
                s = getOne(new LambdaQueryWrapper<ChatSession>()
                        .eq(ChatSession::getId1, id1).eq(ChatSession::getId2, id2)
                        .eq(ChatSession::getStatus, "ACTIVE"), false);
                if (s == null) throw race;
            }
        }
        return s;
    }

    /** 落库前锁定会话并复核成员；订单关联、消息和会话时间随同一事务提交。 */
    @org.springframework.transaction.annotation.Transactional
    public void saveMessage(ChatMessage msg) {
        ChatSession s = locked(msg.getSessionId());
        com.delta.common.chat.util.ChatIdentity.requireMember(s,ChatParticipantId.encode(msg.getSenderType(),msg.getSenderId()));
        if ("ORDER".equals(msg.getType()) && ChatParticipantId.isUser(s.getId1()) && ChatParticipantId.isCs(s.getId2())) {
            Long order;
            try {
                String id = com.alibaba.fastjson2.JSON.parseObject(msg.getContent()).getString("id");
                order = Long.parseLong(id);
                if (order <= 0) throw new NumberFormatException();
            } catch (RuntimeException invalid) {
                throw new com.delta.common.exception.BusinessException(400,"订单卡片无效");
            }
            linkOrder(s,order);
        }
        chatMessageMapper.insert(msg);
        LocalDateTime now = LocalDateTime.now();
        lambdaUpdate().eq(ChatSession::getId, msg.getSessionId())
                .set(ChatSession::getLastMessageAt, now).update();
    }

    public Page<ChatMessage> listMessages(Long sessionId, int page, int size) {
        return chatMessageMapper.selectPage(new Page<>(Math.max(1,page), Math.max(1,Math.min(size,100))),
                new LambdaQueryWrapper<ChatMessage>().eq(ChatMessage::getSessionId, sessionId)
                        .orderByDesc(ChatMessage::getCreatedAt,ChatMessage::getId));
    }

    /** 标记会话中非当前用户发送的未读消息为已读，userKey 格式 "USER:123" / "PLAYER:456" / "CS:1" */
    @org.springframework.transaction.annotation.Transactional
    public int markRead(Long sessionId, String userKey) {
        String[] parts = userKey.split(":", 2);
        if (parts.length != 2) return 0;
        String senderType = parts[0];
        var s = locked(sessionId);
        long encoded = ChatParticipantId.encode(senderType, Long.parseLong(parts[1]));
        if (s == null || !(Long.valueOf(encoded).equals(s.getId1()) || Long.valueOf(encoded).equals(s.getId2())))
            throw new com.delta.common.exception.BusinessException(403,"无权限操作该会话");
        return chatMessageMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<ChatMessage>()
                .eq(ChatMessage::getSessionId, sessionId)
                .eq(ChatMessage::getIsRead, 0)
                .ne(ChatMessage::getSenderType, senderType)
                .set(ChatMessage::getIsRead, 1));
    }
}
