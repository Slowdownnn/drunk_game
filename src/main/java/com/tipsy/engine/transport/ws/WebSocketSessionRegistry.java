package com.tipsy.engine.transport.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tipsy.engine.room.RoomOutboundPort;
import com.tipsy.engine.transport.dto.S2CEnvelope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Component
public class WebSocketSessionRegistry implements RoomOutboundPort {

    private static final Logger log = LoggerFactory.getLogger(WebSocketSessionRegistry.class);
    private static final int SEND_TIME_LIMIT_MS = 15_000;
    private static final int BUFFER_SIZE_LIMIT_BYTES = 1024 * 1024;

    private final ObjectMapper objectMapper;
    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();
    private final Map<String, String> sessionRoomMap = new ConcurrentHashMap<>();
    /** Per-session serial send queue: a stalled phone must never block the room mailbox thread or slow other players. */
    private final Map<String, ExecutorService> senders = new ConcurrentHashMap<>();

    public WebSocketSessionRegistry(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void register(WebSocketSession rawSession) {
        sessions.put(rawSession.getId(), new ConcurrentWebSocketSessionDecorator(
                rawSession, SEND_TIME_LIMIT_MS, BUFFER_SIZE_LIMIT_BYTES
        ));
        // 发送队列与会话同生命周期：在 register 时创建，杜绝 sendToSession 里 computeIfAbsent
        // 与 unregister/shutdownNow 之间的竞态（原先并发下会泄漏单线程执行器）
        senders.computeIfAbsent(rawSession.getId(), id ->
                Executors.newSingleThreadExecutor(Thread.ofVirtual().name("ws-send-" + id, 0).factory()));
    }

    public String unregister(String sessionId) {
        sessions.remove(sessionId);
        shutdownSender(sessionId);
        return sessionRoomMap.remove(sessionId);
    }

    public void bindRoom(String sessionId, String roomCode) {
        sessionRoomMap.put(sessionId, roomCode);
    }

    public String getBoundRoom(String sessionId) {
        return sessionRoomMap.get(sessionId);
    }

    private void shutdownSender(String sessionId) {
        ExecutorService sender = senders.remove(sessionId);
        if (sender != null) {
            sender.shutdownNow();
        }
    }

    @Override
    public void sendToSession(String sessionId, S2CEnvelope envelope) {
        if (sessionId == null) {
            return;
        }
        WebSocketSession ws = sessions.get(sessionId);
        if (ws == null || !ws.isOpen()) {
            return;
        }
        final String json;
        try {
            json = objectMapper.writeValueAsString(envelope);
        } catch (Exception ex) {
            log.warn("Failed to serialize envelope for session={}: {}", sessionId, ex.getMessage());
            return;
        }
        ExecutorService sender = senders.get(sessionId);
        if (sender == null) {
            return;
        }
        try {
            sender.execute(() -> {
                try {
                    ws.sendMessage(new TextMessage(json));
                } catch (Exception ex) {
                    log.warn("Failed to send WebSocket message to session={}, closing broken session: {}", sessionId, ex.getMessage());
                    try {
                        ws.close();
                    } catch (Exception ignored) {
                    }
                }
            });
        } catch (Exception rejected) {
            // sender 已关闭（连接刚断开），忽略即可
        }
    }

    /** 等队列里的消息（如踢人提示）发完后再关闭连接，而不是 shutdownNow 直接掐断。 */
    @Override
    public void closeSessionGracefully(String sessionId, int code, String reason) {
        WebSocketSession ws = sessions.get(sessionId);
        ExecutorService sender = senders.get(sessionId);
        if (ws == null || sender == null) {
            return;
        }
        try {
            sender.execute(() -> {
                try {
                    ws.close(new CloseStatus(code, reason));
                } catch (Exception ignored) {
                }
            });
        } catch (Exception rejected) {
            // sender 已关闭（连接刚断开），忽略即可
        }
    }

    @Override
    public void onSessionReplaced(String oldSessionId) {
        sessionRoomMap.remove(oldSessionId);
        shutdownSender(oldSessionId);
        WebSocketSession oldWs = sessions.remove(oldSessionId);
        if (oldWs != null && oldWs.isOpen()) {
            try {
                oldWs.close(new CloseStatus(4001, "SESSION_REPLACED"));
            } catch (Exception ignored) {
            }
        }
    }
}
