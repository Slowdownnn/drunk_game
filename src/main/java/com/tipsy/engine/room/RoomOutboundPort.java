package com.tipsy.engine.room;

import com.tipsy.engine.transport.dto.S2CEnvelope;

public interface RoomOutboundPort {

    void sendToSession(String sessionId, S2CEnvelope envelope);

    default void onSessionReplaced(String oldSessionId) {
    }

    /** 把会话连接上的待发消息（如错误提示）发完之后再以给定状态码关闭连接。 */
    default void closeSessionGracefully(String sessionId, int code, String reason) {
    }
}
