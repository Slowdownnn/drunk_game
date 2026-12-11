package com.tipsy.engine.spi;

import com.tipsy.engine.pipeline.PenaltyPlan;

public interface ModifierHook {
    String id();

    String name();

    String announcement();

    default int order() {
        return 100;
    }

    default int defaultDurationRounds() {
        return 2;
    }

    default boolean grantsConsolationCard() {
        return false;
    }

    default boolean isForbiddenWordModifier() {
        return false;
    }

    PenaltyPlan onPenalty(PenaltyPlan plan, RoomSnapshot snapshot);
}
