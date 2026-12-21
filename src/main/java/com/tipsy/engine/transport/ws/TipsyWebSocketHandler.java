package com.tipsy.engine.transport.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tipsy.engine.common.ErrorCode;
import com.tipsy.engine.common.TipsyException;
import com.tipsy.engine.room.ClientRole;
import com.tipsy.engine.room.RoomActor;
import com.tipsy.engine.room.RoomCommand;
import com.tipsy.engine.room.RoomManager;
import com.tipsy.engine.transport.dto.C2SEnvelope;
import com.tipsy.engine.transport.dto.S2CEnvelope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.time.Clock;
import java.util.Map;

/**
 * WebSocket 接入处理器：仅做协议反序列化、会话绑定与向 RoomActor 投递命令，不含游戏逻辑。
 */
@Component
public class TipsyWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(TipsyWebSocketHandler.class);

    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final RoomManager roomManager;
    private final WebSocketSessionRegistry sessionRegistry;

    public TipsyWebSocketHandler(
            ObjectMapper objectMapper,
            Clock clock,
            RoomManager roomManager,
            WebSocketSessionRegistry sessionRegistry
    ) {
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.roomManager = roomManager;
        this.sessionRegistry = sessionRegistry;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        sessionRegistry.register(session);
        log.debug("WebSocket connected: session={}", session.getId());
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        String sessionId = session.getId();
        C2SEnvelope env;
        try {
            env = objectMapper.readValue(message.getPayload(), C2SEnvelope.class);
        } catch (Exception ex) {
            sendDirectError(sessionId, null, ErrorCode.BAD_PROTOCOL, "JSON 格式解析失败");
            return;
        }
        if (env == null) {
            // 字面量 "null" 会反序列化为 null 引用，直接回错误包而不是抛 NPE 触发 1011 断连
            sendDirectError(sessionId, null, ErrorCode.BAD_PROTOCOL, "JSON 格式解析失败");
            return;
        }

        if (env.type() == null || env.type().isBlank()) {
            sendDirectError(sessionId, env.reqId(), ErrorCode.BAD_PROTOCOL, "缺少消息类型 type");
            return;
        }

        String type = env.type().trim().toUpperCase();
        try {
            switch (type) {
                case "PING" -> {
                    long nowMs = clock.instant().toEpochMilli();
                    String boundCode = sessionRegistry.getBoundRoom(sessionId);
                    long snapshotSeq = boundCode != null
                            ? roomManager.findRoom(boundCode).map(RoomActor::currentSnapshotSeq).orElse(-1L)
                            : 0L;
                    sessionRegistry.sendToSession(sessionId, new S2CEnvelope(
                            "PONG",
                            env.reqId(),
                            0,
                            0,
                            nowMs,
                            Map.of(
                                    "clientTime", env.clientTime() != null ? env.clientTime() : nowMs,
                                    "serverTime", nowMs,
                                    "snapshotSeq", snapshotSeq
                            )
                    ));
                }
                case "SYNC" -> {
                    RoomActor room = requireBoundRoom(sessionId);
                    room.submit(new RoomCommand.SyncCommand(sessionId, env.reqId()));
                }
                case "AWAY" -> {
                    String boundCode = sessionRegistry.getBoundRoom(sessionId);
                    if (boundCode != null) {
                        roomManager.findRoom(boundCode)
                                .ifPresent(room -> room.submit(new RoomCommand.AwayCommand(sessionId, null)));
                    }
                }
                case "JOIN" -> {
                    String roomCode = env.payloadString("roomCode");
                    String nickname = env.payloadString("nickname");
                    ClientRole role = ClientRole.fromString(env.payloadString("role"));
                    leavePreviousRoom(sessionId, roomCode);
                    RoomActor room = roomManager.getRequiredRoom(roomCode);
                    sessionRegistry.bindRoom(sessionId, room.roomCode());
                    room.submit(new RoomCommand.JoinCommand(sessionId, env.reqId(), nickname, role));
                }
                case "RECONNECT" -> {
                    String roomCode = env.payloadString("roomCode");
                    String playerToken = env.payloadString("playerToken");
                    ClientRole role = ClientRole.fromString(env.payloadString("role"));
                    leavePreviousRoom(sessionId, roomCode);
                    RoomActor room = roomManager.getRequiredRoom(roomCode);
                    sessionRegistry.bindRoom(sessionId, room.roomCode());
                    room.submit(new RoomCommand.ReconnectCommand(sessionId, env.reqId(), playerToken, role));
                }
                case "ROOM_COMMAND" -> {
                    RoomActor room = requireBoundRoom(sessionId);
                    String command = env.payloadString("command");
                    room.submit(new RoomCommand.HostCommand(sessionId, env.reqId(), command, env.safePayload()));
                }
                case "GAME_ACTION" -> {
                    RoomActor room = requireBoundRoom(sessionId);
                    String actionType = env.payloadString("actionType");
                    room.submit(new RoomCommand.GameActionCommand(
                            sessionId,
                            env.reqId(),
                            env.phaseVersion(),
                            actionType,
                            env.safePayload()
                    ));
                }
                case "USE_ITEM" -> {
                    RoomActor room = requireBoundRoom(sessionId);
                    String itemInstanceId = env.payloadString("itemInstanceId");
                    String targetPlayerId = env.payloadString("targetPlayerId");
                    boolean skip = Boolean.parseBoolean(String.valueOf(env.safePayload().getOrDefault("skip", false)));
                    room.submit(new RoomCommand.UseItemCommand(
                            sessionId,
                            env.reqId(),
                            env.phaseVersion(),
                            itemInstanceId,
                            targetPlayerId,
                            skip
                    ));
                }
                case "REPORT_QUEST" -> {
                    RoomActor room = requireBoundRoom(sessionId);
                    String action = env.payloadString("action");
                    String targetPlayerId = env.payloadString("targetPlayerId");
                    Object rawApprove = env.safePayload().get("approve");
                    Boolean approve = rawApprove == null ? null : Boolean.parseBoolean(String.valueOf(rawApprove));
                    room.submit(new RoomCommand.QuestCommand(
                            sessionId,
                            env.reqId(),
                            action,
                            targetPlayerId,
                            approve
                    ));
                }
                case "SUBMIT_PROMPT" -> {
                    RoomActor room = requireBoundRoom(sessionId);
                    String category = env.payloadString("category");
                    String text = env.payloadString("text");
                    boolean persist = Boolean.parseBoolean(String.valueOf(env.safePayload().getOrDefault("persist", false)));
                    room.submit(new RoomCommand.SubmitPromptCommand(
                            sessionId,
                            env.reqId(),
                            category,
                            text,
                            persist
                    ));
                }
                case "RENAME" -> {
                    RoomActor room = requireBoundRoom(sessionId);
                    String nickname = env.payloadString("nickname");
                    room.submit(new RoomCommand.RenameCommand(sessionId, env.reqId(), nickname));
                }
                default -> sendDirectError(sessionId, env.reqId(), ErrorCode.BAD_PROTOCOL, "不支持的事件类型: " + type);
            }
        } catch (TipsyException bizEx) {
            sendDirectError(sessionId, env.reqId(), bizEx.errorCode(), bizEx.getMessage());
        } catch (Exception ex) {
            log.error("Unexpected WebSocket dispatch error: session={}", sessionId, ex);
            sendDirectError(sessionId, env.reqId(), ErrorCode.INTERNAL_ERROR, ErrorCode.INTERNAL_ERROR.defaultMessage());
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        String sessionId = session.getId();
        String boundRoomCode = sessionRegistry.unregister(sessionId);
        if (boundRoomCode != null) {
            roomManager.findRoom(boundRoomCode)
                    .ifPresent(room -> room.submit(new RoomCommand.DisconnectCommand(sessionId)));
        }
        log.debug("WebSocket closed: session={}, status={}", sessionId, status);
    }

    private RoomActor requireBoundRoom(String sessionId) {
        String boundCode = sessionRegistry.getBoundRoom(sessionId);
        if (boundCode == null) {
            throw new TipsyException(ErrorCode.INVALID_TOKEN, "请先发送 JOIN 或 RECONNECT 加入房间");
        }
        return roomManager.getRequiredRoom(boundCode);
    }

    /** 同一连接切换房间前，先向旧房间投递断连指令，避免旧房间留下永远在线的幽灵玩家。 */
    private void leavePreviousRoom(String sessionId, String newRoomCode) {
        String oldCode = sessionRegistry.getBoundRoom(sessionId);
        if (oldCode == null || oldCode.equals(newRoomCode == null ? "" : newRoomCode.trim())) {
            return;
        }
        roomManager.findRoom(oldCode)
                .ifPresent(oldRoom -> oldRoom.submit(new RoomCommand.DisconnectCommand(sessionId)));
    }

    private void sendDirectError(String sessionId, String reqId, ErrorCode code, String msg) {
        long nowMs = clock.instant().toEpochMilli();
        sessionRegistry.sendToSession(sessionId, new S2CEnvelope(
                "ERROR",
                reqId,
                0,
                0,
                nowMs,
                new RoomActor.ErrorPayload(code.code(), msg)
        ));
    }
}
