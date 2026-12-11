package com.tipsy.engine.spi;

public record GameDescriptor(
        String id,
        String name,
        String shortRule,
        int minPlayers,
        int maxPlayers,
        String pace,
        String paceLabel,
        String intensity,
        String intensityLabel,
        boolean supportsDisplay
) {
    public static GameDescriptor fromMeta(GameMeta meta) {
        return new GameDescriptor(
                meta.id(),
                meta.name(),
                meta.shortRule(),
                meta.minPlayers(),
                meta.maxPlayers(),
                meta.pace().name(),
                meta.pace().label(),
                meta.intensity().name(),
                meta.intensity().label(),
                meta.supportsDisplay()
        );
    }
}
