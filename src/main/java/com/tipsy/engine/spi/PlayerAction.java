package com.tipsy.engine.spi;

import java.util.LinkedHashMap;
import java.util.Map;

public record PlayerAction(
        String playerId,
        String actionType,
        Map<String, Object> data
) {
    public PlayerAction {
        data = copyWithoutNulls(data);
    }

    private static Map<String, Object> copyWithoutNulls(Map<String, Object> raw) {
        if (raw == null) {
            return Map.of();
        }
        Map<String, Object> clean = new LinkedHashMap<>();
        raw.forEach((k, v) -> {
            if (v != null) {
                clean.put(k, v);
            }
        });
        return Map.copyOf(clean);
    }

    public String getString(String key) {
        Object val = data.get(key);
        return val == null ? null : String.valueOf(val);
    }

    public int getInt(String key, int defaultValue) {
        Object val = data.get(key);
        if (val instanceof Number num) {
            return num.intValue();
        }
        if (val instanceof String s) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    public long getLong(String key, long defaultValue) {
        Object val = data.get(key);
        if (val instanceof Number num) {
            return num.longValue();
        }
        if (val instanceof String s) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException ignored) {
                return defaultValue;
            }
        }
        return defaultValue;
    }
}
