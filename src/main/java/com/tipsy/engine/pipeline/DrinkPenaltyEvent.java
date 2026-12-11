package com.tipsy.engine.pipeline;

import java.util.Map;
import java.util.UUID;

/**
 * 统一惩罚事件：所有小游戏、暗线、举报均只产出该事件，不直接扣减玩家杯数。
 */
public record DrinkPenaltyEvent(
        String eventId,
        String sourceType,
        String sourceId,
        String targetPlayerId,
        String causedByPlayerId,
        double baseUnits,
        String reason,
        boolean interceptable,
        Map<String, Object> ext
) {
    public DrinkPenaltyEvent {
        if (eventId == null || eventId.isBlank()) {
            eventId = UUID.randomUUID().toString().substring(0, 8);
        }
        if (sourceType == null || sourceType.isBlank()) {
            sourceType = "GAME";
        }
        if (ext == null) {
            ext = Map.of();
        } else {
            ext = Map.copyOf(ext);
        }
    }

    public static DrinkPenaltyEvent fromGame(
            String gameId,
            String targetPlayerId,
            String causedByPlayerId,
            double baseUnits,
            String reason
    ) {
        return new DrinkPenaltyEvent(
                UUID.randomUUID().toString().substring(0, 8),
                "GAME",
                gameId,
                targetPlayerId,
                causedByPlayerId,
                baseUnits,
                reason,
                true,
                Map.of()
        );
    }
}
