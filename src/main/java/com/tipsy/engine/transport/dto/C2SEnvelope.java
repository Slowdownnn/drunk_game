package com.tipsy.engine.transport.dto;

import java.util.Map;

public record C2SEnvelope(
        String type,
        String reqId,
        Integer phaseVersion,
        Long clientTime,
        Map<String, Object> payload
) {
    public Map<String, Object> safePayload() {
        return payload == null ? Map.of() : payload;
    }

    public String payloadString(String key) {
        if (payload == null) {
            return null;
        }
        Object v = payload.get(key);
        return v == null ? null : String.valueOf(v);
    }
}
