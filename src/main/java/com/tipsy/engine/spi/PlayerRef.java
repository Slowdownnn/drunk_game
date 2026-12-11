package com.tipsy.engine.spi;

public record PlayerRef(
        String playerId,
        String nickname,
        int seatNumber,
        boolean online
) {
}
