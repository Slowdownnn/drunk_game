package com.tipsy.engine.spi;

public record HeldItemDto(
        String instanceId,
        String cardId,
        String name,
        String description,
        String timing,
        boolean requiresTarget
) {
}
