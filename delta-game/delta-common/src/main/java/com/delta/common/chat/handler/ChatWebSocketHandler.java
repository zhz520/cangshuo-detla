package com.delta.common.chat.handler;

import com.alibaba.fastjson2.JSON;
import com.delta.common.chat.domain.entity.ChatMessage;
import com.delta.common.chat.domain.entity.ChatSession;
import com.delta.common.chat.service.ChatServiceImpl;
import com.delta.common.chat.util.ChatParticipantId;
import com.delta.common.observability.LogContext;
import com.delta.common.websocket.ChatHandshakeInterceptor;
import com.delta.common.security.service.TokenService;
import com.delta.common.security.service.RateLimitService;
import com.delta.common.websocket.manager.WebSocketSessionManager;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantProperties;
import org.springframework.beans.factory.annotation.Autowired;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
@RequiredArgsConstructor
public class ChatWebSocketHandler extends TextWebSocketHandler {
    @Autowired private org.springframework.context.ApplicationEventPublisher scheduleOutcomes;
    private final WebSocketSessionManager sessionManager;
    private final ChatServiceImpl chatService;
    private final TokenService tokenService;
    private final RateLimitService limits;
    @Autowired(required = false)
    private TenantProperties tenantProperties;
    @Autowired(required = false)
    private com.delta.common.moderation.TextModerationService moderation;

    /** session -> userKey 映射，用于断开时清理 */
    private final ConcurrentHashMap<String, String> sessionUserMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> unauthenticated = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, WebSocketSession> activeSessions = new ConcurrentHashMap<>();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        if(sharedMode() && tenantId(session)==null){closeQuietly(session);return;}
        try (var tenant = openTenant(session); var diagnostics = sessionContext(session).open()) {
            session.setTextMessageSizeLimit(16384);
            activeSessions.put(session.getId(),session);
            unauthenticated.put(session.getId(),System.currentTimeMillis());
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        String tenantId=tenantId(session);
        if(sharedMode()&&tenantId==null){closeQuietly(session);return;}
        try (var tenant = openTenant(session)) {
            handleFrameAs(session, sessionContext(session).withPrincipal(null), () -> processTextMessage(session, message));
        }
    }

    /** 首帧以当前租户的有效凭证绑定聊天身份；后续帧重新核对会话，撤销后关闭连接。 */
    private void processTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        Map<String, Object> data = JSON.parseObject(message.getPayload());
        if(data==null){closeQuietly(session);return;}
        if(!sessionUserMap.containsKey(session.getId())){
            if(!"auth".equalsIgnoreCase(String.valueOf(data.get("type")))){closeQuietly(session);return;}
            String token=String.valueOf(data.get("token"));
            Map<String,Object> principal=tokenService.authenticate(token);
            if(principal==null){closeQuietly(session);return;}
            String chatRole=data.get("chatRole")==null?null:String.valueOf(data.get("chatRole"));
            String userType;
            try {userType=com.delta.common.chat.util.ChatIdentity.role((String)principal.get("userType"),chatRole);}
            catch(com.delta.common.exception.BusinessException e){closeQuietly(session);return;}
            LogContext verified = LogContext.capture().withPrincipal(principal);
            handleFrameAs(session, verified, () -> {
                Long userId=((Number)principal.get("userId")).longValue();
                String userKey=WebSocketSessionManager.buildKey(tenantId(session),userType,userId);
                WebSocketSession replaced=sessionManager.add(userKey,session);
                if(replaced!=null&&replaced!=session)closeQuietly(replaced);
                sessionUserMap.put(session.getId(),userKey);
                session.getAttributes().put("authenticatedToken",token);
                session.getAttributes().put("authenticatedUserType",userType);
                session.getAttributes().put("authenticatedUserId",userId);
                session.getAttributes().put(ChatHandshakeInterceptor.LOG_CONTEXT, verified);
                unauthenticated.remove(session.getId());
                session.sendMessage(new TextMessage("{\"type\":\"auth\",\"success\":true}"));
                log.info("WebSocket authenticated");
            });
            return;
        }
        Object authenticatedToken=session.getAttributes().get("authenticatedToken");
        var principal = authenticatedToken instanceof String token ? tokenService.authenticate(token) : null;
        if(principal == null){
            session.getAttributes().put(ChatHandshakeInterceptor.LOG_CONTEXT, LogContext.capture().withPrincipal(null));
            closeQuietly(session);
            return;
        }
        handleFrameAs(session, LogContext.capture().withPrincipal(principal), () -> processAuthenticatedMessage(session, data));
    }

    private void handleFrameAs(WebSocketSession session, LogContext context, SessionTask task) throws IOException {
        try (var diagnostics = context.open()) {
            try {
                task.run();
            } catch (Exception failure) {
                // Same close status as Spring's exception decorator, without logging its session URI or frame.
                log.warn("WebSocket message failed: errorType={}", failure.getClass().getSimpleName());
                if (session.isOpen()) session.close(CloseStatus.SERVER_ERROR);
            }
        }
    }

    private void processAuthenticatedMessage(WebSocketSession session, Map<String, Object> data) throws Exception {
        String msgType = (String) data.get("type");

        // 心跳消息：只做应答，不落库、不推送
        if ("ping".equalsIgnoreCase(msgType)) {
            try {
                session.sendMessage(new TextMessage("{\"type\":\"pong\"}"));
            } catch (Exception e) {
                log.warn("发送pong心跳失败: {}", e.getClass().getSimpleName());
            }
            return;
        }

        String action = (String) data.getOrDefault("action", "send");

        if ("markRead".equals(action)) {
            // 标记已读
            Long sessionId = Long.parseLong(data.get("sessionId").toString());
            String userKey = sessionUserMap.get(session.getId());
            if (userKey != null) {
                String userType=(String)session.getAttributes().get("authenticatedUserType");
                Object id=session.getAttributes().get("authenticatedUserId");
                if(!(id instanceof Number number)){closeQuietly(session);return;}
                com.delta.common.chat.util.ChatIdentity.requireMember(chatService.getById(sessionId),
                        com.delta.common.chat.util.ChatIdentity.encoded(userType,number.longValue()));
                chatService.markRead(sessionId, userType + ":" + number.longValue());
            }
            return;
        }

        // 发送消息
        Long sid = Long.parseLong(data.get("sessionId").toString());
        ChatSession chatSession = chatService.getById(sid);
        if (chatSession == null || chatSession.getId1() == null || chatSession.getId2() == null) {
            log.warn("WebSocket发送: 会话不存在或无效, sessionId={}", sid);
            return;
        }

        String userKey = sessionUserMap.get(session.getId());
        if (userKey == null) {
            log.warn("WebSocket会话未绑定用户, 丢弃消息");
            closeQuietly(session);
            return;
        }
        try { limits.check("chat-message:"+userKey,30,60); }
        catch (com.delta.common.exception.BusinessException error) {
            closeQuietly(session);
            return;
        }
        String senderType = (String) session.getAttributes().get("authenticatedUserType");
        Object authenticatedId = session.getAttributes().get("authenticatedUserId");
        if (senderType == null || !(authenticatedId instanceof Number number)) {
            closeQuietly(session);
            return;
        }
        long rawSenderId = number.longValue();
        String chatRole = (String) data.get("chatRole");
        senderType=com.delta.common.chat.util.ChatIdentity.role(senderType,chatRole);
        long encodedSenderId = ChatParticipantId.encode(senderType, rawSenderId);
        if (!"ACTIVE".equals(chatSession.getStatus()) || !isSessionMember(chatSession, encodedSenderId)) {
            log.warn("WebSocket发送: 非会话成员禁止发消息, encodedId={}, sessionId={}", encodedSenderId, sid);
            return;
        }

        ChatMessage msg = new ChatMessage();
        msg.setSessionId(sid);
        msg.setSenderType(senderType);
        msg.setSenderId(rawSenderId);
        msg.setType(msgType != null ? msgType : "TEXT");

        String content = (String) data.get("content");
        com.delta.common.chat.util.ChatIdentity.validateMessage(msg.getType(),content);
        String moderated = !"IMAGE".equals(msg.getType()) && moderation != null
                ? moderation.mask(content)
                : com.delta.common.chat.util.ChatIdentity.moderate(msg.getType(), content);
        msg.setContent(moderated);
        msg.setCreatedAt(java.time.LocalDateTime.now());
        msg.setIsRead(0);
        chatService.saveMessage(msg);

        pushToSessionMembers(msg);
    }

    private boolean isSessionMember(ChatSession s, long myEncodedId) {
        if (s == null) return false;
        return (s.getId1() != null && s.getId1().equals(myEncodedId)) || (s.getId2() != null && s.getId2().equals(myEncodedId));
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable error) {
        try (var tenant = openTenant(session); var diagnostics = sessionContext(session).open()) {
            log.warn("WebSocket transport failed: errorType={}", error.getClass().getSimpleName());
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        try (var tenant = openTenant(session); var diagnostics = sessionContext(session).open()) {
            activeSessions.remove(session.getId());
            unauthenticated.remove(session.getId());
            String userKey = sessionUserMap.remove(session.getId());
            if (userKey != null) sessionManager.remove(userKey, session);
            log.info("WebSocket disconnected");
        }
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=30000)
    public void closeStaleUnauthenticated() {
        com.delta.common.tenant.TenantScheduler.runSystem("websocket-session-sweep", scheduleOutcomes, this::sweepLocalSessions);
    }

    private void sweepLocalSessions() {
        long cutoff=System.currentTimeMillis()-30000;
        activeSessions.forEach((id,session)->{
            if(!session.isOpen()){afterConnectionClosed(session,CloseStatus.SESSION_NOT_RELIABLE);return;}
            Long started=unauthenticated.get(id);
            if(started!=null&&started<cutoff){closeQuietly(session);return;}
            Object token=session.getAttributes().get("authenticatedToken");
            if(token instanceof String value){
                runInTenant(session,()->{if(tokenService.authenticate(value)==null)closeQuietly(session);});
            }
        });
    }

    /** 推送消息给会话中另一参与者（排除发送者） */
    public void pushToSessionMembers(ChatMessage msg) {
        ChatSession s = chatService.getById(msg.getSessionId());
        if (s == null || s.getId1() == null || s.getId2() == null) return;
        String senderKey = WebSocketSessionManager.buildKey(TenantContext.currentIdOrNull(),msg.getSenderType(), msg.getSenderId());
        long senderEncoded = ChatParticipantId.encode(msg.getSenderType(), msg.getSenderId());
        if (!isSessionMember(s,senderEncoded)) return; // handoff committed between persistence and fan-out
        String msgJson = JSON.toJSONString(msg);
        // 对方 id1 或 id2（编码ID）→ userType:rawId
        long otherEncoded = s.getId1().equals(senderEncoded) ? s.getId2() : s.getId1();
        String otherType = ChatParticipantId.getEntityType(otherEncoded) == 1 ? "USER" :
                ChatParticipantId.getEntityType(otherEncoded) == 2 ? "PLAYER" : "CS";
        long rawOther = ChatParticipantId.getRawId(otherEncoded);
        pushToMember(otherType, String.valueOf(rawOther), senderKey, msgJson);
        if ("CS".equals(otherType)) pushToMember("ADMIN", String.valueOf(rawOther), senderKey, msgJson);
    }

    /** 提交转接后只发送工作台刷新提示，订单和交接备注仍须用有权访问的接口读取。 */
    @org.springframework.transaction.event.TransactionalEventListener(phase = org.springframework.transaction.event.TransactionPhase.AFTER_COMMIT)
    public void notifyHandoff(com.delta.common.chat.service.ChatHandoffService.Transferred event) {
        if (sharedMode() && TenantContext.currentIdOrNull() == null) return;
        // Hints have no customer/order/note payload. Both clients reload their authorized projections.
        signalWorkbench("CS",event.previous());
        var hint = JSON.toJSONString(Map.of("type","workbench_changed","handoff","received","sessionId",event.sessionId()));
        pushToMember("CS",Long.toString(event.recipient()),"",hint);
    }

    /** A payload-free hint; the authorized HTTP endpoint remains the data source. */
    public void signalWorkbench(String receiverType, long receiverId) {
        if (receiverId <= 0) return;
        if (sharedMode() && TenantContext.currentIdOrNull() == null) {
            log.warn("共享模式下缺少租户上下文，忽略工作台通知");
            return;
        }
        String role = "ADMIN".equals(receiverType) ? "CS" : receiverType;
        if (!java.util.Set.of("USER","PLAYER","CS").contains(role)) return;
        pushToMember(role, Long.toString(receiverId), "", "{\"type\":\"workbench_changed\"}");
    }

    private void pushToMember(String userType, String memberId, String senderKey, String msgJson) {
        String key = WebSocketSessionManager.buildKey(TenantContext.currentIdOrNull(),userType, Long.valueOf(memberId));
        if (key.equals(senderKey)) return; // 不推送给发送者
        WebSocketSession memberSession = sessionManager.get(key);
        if (memberSession != null && memberSession.isOpen()) {
            try {
                Object token=memberSession.getAttributes().get("authenticatedToken");
                if(!(token instanceof String value)||tokenService.authenticate(value)==null){closeQuietly(memberSession);return;}
                memberSession.sendMessage(new TextMessage(msgJson));
            } catch (IOException | RuntimeException e) {
                closeQuietly(memberSession);
                log.warn("推送消息到{}失败", key);
            }
        }
    }

    private void closeQuietly(WebSocketSession session) {
        try { session.close(); } catch (IOException ignored) {}
    }

    private String tenantId(WebSocketSession session){
        Object value=session.getAttributes().get("tenantId");
        return value instanceof String tenant&&!tenant.isBlank()?tenant:null;
    }

    private TenantContext.Scope openTenant(WebSocketSession session) {
        String id = tenantId(session);
        return id == null ? null : TenantContext.open(id);
    }

    private LogContext sessionContext(WebSocketSession session) {
        Object context = session.getAttributes().get(ChatHandshakeInterceptor.LOG_CONTEXT);
        return context instanceof LogContext trusted ? trusted : LogContext.request();
    }

    private boolean sharedMode(){return tenantProperties!=null&&tenantProperties.isEnabled();}

    private void runInTenant(WebSocketSession session,SessionTask task){
        try (var tenant = openTenant(session); var diagnostics = LogContext.capture().open()) {
            task.run();
        } catch(Exception error){
            com.delta.common.tenant.BackgroundJobOutcome.record(scheduleOutcomes, "websocket-session-sweep", "session_failed");
            closeQuietly(session);
        }
    }

    @FunctionalInterface
    private interface SessionTask{void run()throws Exception;}
}
