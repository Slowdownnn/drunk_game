package com.tipsy.engine.spi;

import com.tipsy.engine.pipeline.PenaltyPlan;

public interface ItemCard {
    String id();

    String name();

    String description();

    ItemTiming timing();

    default boolean requiresTargetPlayer() {
        return false;
    }

    default double proactiveBonusUnits() {
        return 0.0;
    }

    default boolean isStealItemCard() {
        return false;
    }

    PenaltyPlan applyOnPenalty(PenaltyPlan plan, String holderId, String targetId, RoomSnapshot snapshot);
}
