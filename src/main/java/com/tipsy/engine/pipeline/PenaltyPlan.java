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
}
