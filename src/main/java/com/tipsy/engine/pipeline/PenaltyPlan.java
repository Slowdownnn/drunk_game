package com.tipsy.engine.pipeline;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public record PenaltyPlan(
        String planId,
        List<DrinkPenaltyEvent> originEvents,
        List<PenaltyEntry> entries,
        List<String> causalChain,
        boolean interceptable
) {
    public PenaltyPlan {
        if (planId == null || planId.isBlank()) {
            planId = UUID.randomUUID().toString().substring(0, 8);
        }
        originEvents = originEvents == null ? List.of() : List.copyOf(originEvents);
        entries = entries == null ? List.of() : List.copyOf(entries);
        causalChain = causalChain == null ? List.of() : List.copyOf(causalChain);
    }

    public boolean hasPenalizedPlayer(String playerId) {
        return entries.stream().anyMatch(e -> e.playerId().equals(playerId) && e.units() > 0);
    }

    public PenaltyPlan withAppendedNote(String note) {
        List<String> nextChain = new ArrayList<>(causalChain);
        nextChain.add(note);
        return new PenaltyPlan(planId, originEvents, entries, nextChain, interceptable);
    }

    /** 剔除指定玩家的罚酒条目（例如改命窗口期被踢出房间时）；没有该玩家条目则原样返回。 */
    public PenaltyPlan withoutPlayer(String playerId) {
        List<PenaltyEntry> filtered = entries.stream()
                .filter(e -> !e.playerId().equals(playerId))
                .toList();
        if (filtered.size() == entries.size()) {
            return this;
        }
        return new PenaltyPlan(planId, originEvents, filtered, causalChain, interceptable);
    }
}
