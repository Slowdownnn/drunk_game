package com.tipsy.engine.spi;

public interface SideQuest {
    String id();

    String descriptionTemplate();

    int minPlayers();

    double successRewardUnits();

    double caughtPenaltyUnits();

    default boolean requiresTargetName() {
        return descriptionTemplate().contains("{targetName}");
    }
}
