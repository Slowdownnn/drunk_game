package com.tipsy.engine.transport.dto;

import java.util.LinkedHashMap;
import java.util.Map;

public record C2SEnvelope(
        String type,
        String reqId,
        Integer phaseVersion,
        Long clientTime,
        Map<String, Object> payload
) {
    /** 返回剔除 null 值后的负载副本：JSON 显式 null 不允许流入下游（Map.copyOf 拒绝 null 值）。 */
    public Map<String, Object> safePayload() {
        if (payload == null) {
            return Map.of();
        }
        Map<String, Object> clean = new LinkedHashMap<>();
        payload.forEach((k, v) -> {
            if (v != null) {
                clean.put(k, v);
            }
        });
        return clean;
    }

    public String payloadString(String key) {
        if (payload == null) {
            return null;
        }
        Object v = payload.get(key);
        return v == null ? null : String.valueOf(v);
    }
}
