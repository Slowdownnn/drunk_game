package com.tipsy.engine.common;

import org.slf4j.MDC;

public final class MdcScope implements AutoCloseable {

    private MdcScope() {
    }

    public static MdcScope of(String roomCode, String playerId, String gameId) {
        MDC.put("roomCode", roomCode != null ? roomCode : "-");
        MDC.put("playerId", playerId != null ? playerId : "SYSTEM");
        MDC.put("gameId", gameId != null ? gameId : "NONE");
        return new MdcScope();
    }

    @Override
    public void close() {
        MDC.remove("roomCode");
        MDC.remove("playerId");
        MDC.remove("gameId");
    }
}
