package com.tipsy.engine.spi;

import java.util.Map;

public record PlayerAction(
        String playerId,
        String actionType,
        Map<String, Object> data
) {
    public PlayerAction {
        data = data == null ? Map.of() : Map.copyOf(data);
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
