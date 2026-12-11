package com.tipsy.engine.room;

import com.tipsy.engine.transport.dto.S2CEnvelope;

public interface RoomOutboundPort {

    void sendToSession(String sessionId, S2CEnvelope envelope);

    default void onSessionReplaced(String oldSessionId) {
    }
}
