package com.tipsy.engine.room;

public enum ClientRole {
    PLAYER,
    DISPLAY;

    public static ClientRole fromString(String raw) {
        if (raw != null && "DISPLAY".equalsIgnoreCase(raw.trim())) {
            return DISPLAY;
        }
        return PLAYER;
    }
}
