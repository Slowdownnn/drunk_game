package com.tipsy.engine.spi;

import com.tipsy.engine.pipeline.DrinkPenaltyEvent;

import java.time.Instant;
import java.util.List;

public record GameStepResult<S>(
        S state,
        boolean stateChanged,
        boolean finished,
        String summaryTitle,
        List<DrinkPenaltyEvent> penalties,
        String toastMessage,
        Instant nextTickAt
) {
    public GameStepResult {
        penalties = penalties == null ? List.of() : List.copyOf(penalties);
    }

    public static <S> GameStepResult<S> unchanged(S state) {
        return new GameStepResult<>(state, false, false, null, List.of(), null, null);
    }

    public static <S> GameStepResult<S> running(S state, Instant nextTickAt) {
        return new GameStepResult<>(state, true, false, null, List.of(), null, nextTickAt);
    }

    public static <S> GameStepResult<S> runningWithToast(S state, String toast, Instant nextTickAt) {
        return new GameStepResult<>(state, true, false, null, List.of(), toast, nextTickAt);
    }

    public static <S> GameStepResult<S> finish(S state, String summaryTitle, List<DrinkPenaltyEvent> penalties) {
        return new GameStepResult<>(state, true, true, summaryTitle, penalties, null, null);
    }
}
