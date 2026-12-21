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

    /** 是否支持房主局内【跳过当前人】快捷控场（回合制/传炸弹玩法返回 true）。 */
    default boolean supportsSkipTurn() {
        return false;
    }

    /** 是否支持房主局内【换一题】快捷控场（出题类玩法返回 true）。 */
    default boolean supportsRerollPrompt() {
        return false;
    }

    /** 是否支持房主局内提前推进阶段（如《无声影帝》观察期提前进入指认投票）。 */
    default boolean supportsAdvancePhase(S state) {
        return false;
    }

    /** 判断指定玩家是否属于本局参战名单（中途新扫码入座的玩家返回 false，前端自动呈现围观态）。 */
    default boolean isParticipant(S state, String playerId) {
        return true;
    }

    /** 房主局内快捷控场：跳过当前回合/强制传出炸弹。 */
    default GameStepResult<S> onHostSkipTurn(S state, GameContext ctx, Instant now) {
        return GameStepResult.unchanged(state);
    }

    /** 房主局内快捷控场：立即抽取新题并重置作答/投票计时。 */
    default GameStepResult<S> onHostRerollPrompt(S state, GameContext ctx, Instant now) {
        return GameStepResult.unchanged(state);
    }

    /** 房主局内快捷控场：提前推进到下一阶段（如观察期提前进入投票期）。 */
    default GameStepResult<S> onHostAdvancePhase(S state, GameContext ctx, Instant now) {
        return GameStepResult.unchanged(state);
    }

    Object buildPlayerView(S state, String viewerPlayerId);

    Object buildScreenView(S state);
}
