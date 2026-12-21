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

    /**
     * 玩家前台在线状态变化钩子（如手机切后台进入 AWAY 暂离，或切回前台恢复 ONLINE）。
     * 用于回合制游戏启动 20 秒暂离自动跳过倒计时，或投票类游戏动态免除暂离玩家阻塞。
     */
    default GameStepResult<S> onPlayerPresenceChanged(
            S state,
            GameContext ctx,
            String playerId,
            boolean activelyOnline,
            Instant now
    ) {
        return GameStepResult.unchanged(state);
    }

    Object buildPlayerView(S state, String viewerPlayerId);

    Object buildScreenView(S state);
}
