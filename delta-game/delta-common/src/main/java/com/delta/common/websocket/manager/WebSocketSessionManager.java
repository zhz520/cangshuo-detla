package com.delta.common.websocket.manager;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;
import java.util.concurrent.ConcurrentHashMap;

/** 保存本节点在线连接，共享模式按租户和聊天身份区分同号用户。 */
@Slf4j
@Component
public class WebSocketSessionManager {
    private final ConcurrentHashMap<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

    public WebSocketSession add(String key, WebSocketSession session) { return sessions.put(key, session); }
    public void remove(String key, WebSocketSession session) { sessions.remove(key, session); }
    public WebSocketSession get(String key) { return sessions.get(key); }
    public boolean isOnline(String key) { return sessions.containsKey(key); }
    public int getOnlineCount() { return sessions.size(); }
    public java.util.Collection<WebSocketSession> getAll() { return sessions.values(); }

    public static String buildKey(String tenantId, String userType, Long userId) {
        String identity = userType + ":" + userId;
        return tenantId == null || tenantId.isBlank() ? identity : tenantId + "|" + identity;
    }
}
