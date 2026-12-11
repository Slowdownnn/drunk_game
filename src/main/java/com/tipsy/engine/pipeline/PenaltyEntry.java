package com.tipsy.engine.pipeline;

import java.util.List;

public record PenaltyEntry(
        String playerId,
        String nickname,
        double units,
        String reason,
        List<String> tags
) {
    public PenaltyEntry {
        tags = tags == null ? List.of() : List.copyOf(tags);
    }
}
