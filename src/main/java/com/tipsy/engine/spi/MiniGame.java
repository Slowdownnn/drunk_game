package com.tipsy.engine.spi;

import java.time.Instant;
import java.util.List;

public interface MiniGame<S> {

    GameStepResult<S> onStart(GameContext ctx, List<PlayerRef> players, Instant now);

    GameStepResult<S> onAction(S state, GameContext ctx, PlayerAction action, Instant now);

    default GameStepResult<S> onTick(S state, GameContext ctx, Instant now) {
        return GameStepResult.unchanged(state);
    }

    default GameStepResult<S> onPlayerLeft(S state, GameContext ctx, String playerId, Instant now) {
        return GameStepResult.unchanged(state);
    }

    Object buildPlayerView(S state, String viewerPlayerId);

    Object buildScreenView(S state);
}
