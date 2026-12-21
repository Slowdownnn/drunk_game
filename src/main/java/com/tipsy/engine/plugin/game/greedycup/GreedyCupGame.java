package com.tipsy.engine.plugin.game.greedycup;

import com.tipsy.engine.common.ErrorCode;
import com.tipsy.engine.common.TipsyException;
import com.tipsy.engine.pipeline.DrinkPenaltyEvent;
import com.tipsy.engine.spi.GameContext;
import com.tipsy.engine.spi.GameMeta;
import com.tipsy.engine.spi.GameStepResult;
import com.tipsy.engine.spi.IntensityLevel;
import com.tipsy.engine.spi.MiniGame;
import com.tipsy.engine.spi.PaceTag;
import com.tipsy.engine.spi.PlayerAction;
import com.tipsy.engine.spi.PlayerRef;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
@GameMeta(
        id = GreedyCupGame.GAME_ID,
        name = "贪心倒酒杯",
        shortRule = "轮流按住往杯里倒酒，松手传给下家。溢出线随机藏在 55~100 之间，谁倒溢出来谁喝。",
        minPlayers = 2,
        maxPlayers = 12,
        pace = PaceTag.LIGHT_STRATEGY,
        intensity = IntensityLevel.NORMAL
)
public class GreedyCupGame implements MiniGame<GreedyCupGame.State> {

    public static final String GAME_ID = "greedy_cup";
    public static final int MIN_THRESHOLD = 55;
    public static final int MAX_THRESHOLD = 100;
    public static final int MIN_POUR_UNITS = 3;
    public static final double POUR_RATE_PER_SEC = 18.0;
    public static final long TURN_TIMEOUT_SECONDS = 25L;
    public static final long AWAY_TURN_TIMEOUT_SECONDS = 20L;
    private static final long NETWORK_GRACE_MS = 180L;

    @Override
    public GameStepResult<State> onStart(GameContext ctx, List<PlayerRef> players, Instant now) {
        List<String> turnOrder = new ArrayList<>();
        Map<String, String> nicknames = new LinkedHashMap<>();
        Set<String> inactive = new LinkedHashSet<>();
        for (PlayerRef p : players) {
            turnOrder.add(p.playerId());
            nicknames.put(p.playerId(), p.nickname());
            if (!p.activelyOnline()) {
                inactive.add(p.playerId());
            }
        }

        List<String> onlinePool = turnOrder.stream().filter(id -> !inactive.contains(id)).toList();
        List<String> pickPool = onlinePool.isEmpty() ? turnOrder : onlinePool;
        String firstPlayer = pickPool.get(ctx.random().nextInt(pickPool.size()));
        int secretThreshold = MIN_THRESHOLD + ctx.random().nextInt(MAX_THRESHOLD - MIN_THRESHOLD + 1);
        boolean firstIsAway = inactive.contains(firstPlayer);
        Instant deadline = now.plusSeconds(firstIsAway ? AWAY_TURN_TIMEOUT_SECONDS : TURN_TIMEOUT_SECONDS);

        State state = new State(
                Phase.POURING,
                turnOrder,
                nicknames,
                firstPlayer,
                0,
                secretThreshold,
                false,
                0L,
                deadline.toEpochMilli(),
                List.of(),
                null,
                inactive,
                firstIsAway
        );
        return GameStepResult.running(state, deadline);
    }

    @Override
    public GameStepResult<State> onAction(State state, GameContext ctx, PlayerAction action, Instant now) {
        if (state.phase() != Phase.POURING) {
            throw new TipsyException(ErrorCode.INVALID_STAGE, "本局已结束");
        }
        if (!state.currentTurnPlayerId().equals(action.playerId())) {
            String turnName = state.nicknames().getOrDefault(state.currentTurnPlayerId(), "其他玩家");
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "当前轮到 " + turnName);
        }

        String type = action.actionType() == null ? "" : action.actionType().trim().toUpperCase();
        return switch (type) {
            case "START_POUR" -> handleStartPour(state, now);
            case "STOP_POUR", "POUR" -> handleFinishPour(state, action, now);
            default -> throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "不支持的操作: " + type);
        };
    }

    @Override
    public GameStepResult<State> onTick(State state, GameContext ctx, Instant now) {
        if (state.phase() != Phase.POURING) {
            return GameStepResult.unchanged(state);
        }
        long nowMs = now.toEpochMilli();

        // 1. 正在按住倒酒且已超过溢出阈值 -> 当场在手里溢出！
        if (state.pouring()) {
            long heldMs = Math.max(0L, nowMs - state.pourStartedAtMs());
            int projectedAdded = computePourAmount(Math.max(0L, heldMs - NETWORK_GRACE_MS));
            if (state.currentLevel() + projectedAdded >= state.secretThreshold()) {
                int added = Math.max(MIN_POUR_UNITS, state.secretThreshold() - state.currentLevel() + 1);
                return triggerOverflow(state, state.currentTurnPlayerId(), added);
            }
            // 回合超时对倒酒同样生效：按住不放也不能拖过回合截止，到点强制结算本次倒酒
            if (nowMs >= state.turnDeadlineMs()) {
                return handleFinishPour(state, new PlayerAction(
                        state.currentTurnPlayerId(), "STOP_POUR", Map.of()), now);
            }
            return new GameStepResult<>(state, false, false, null, List.of(), null, computeNextWakeup(state, nowMs));
        }

        // 2. 回合未操作超时
        if (nowMs >= state.turnDeadlineMs()) {
            String offenderId = state.currentTurnPlayerId();
            String offenderNick = state.nicknames().getOrDefault(offenderId, "超时玩家");
            // 暂离玩家轮到操作等满 20 秒未回来：自动跳过回合交给下家，保留当前杯中水位继续游戏
            if (state.inactivePlayerIds().contains(offenderId) && state.turnOrder().size() >= 2) {
                String nextPlayer = pickNextTurnPlayer(state.turnOrder(), offenderId, state.inactivePlayerIds());
                boolean nextIsAway = state.inactivePlayerIds().contains(nextPlayer);
                Instant nextDeadline = now.plusSeconds(nextIsAway ? AWAY_TURN_TIMEOUT_SECONDS : TURN_TIMEOUT_SECONDS);
                State skipped = new State(
                        Phase.POURING,
                        state.turnOrder(),
                        state.nicknames(),
                        nextPlayer,
                        state.currentLevel(),
                        state.secretThreshold(),
                        false,
                        0L,
                        nextDeadline.toEpochMilli(),
                        state.history(),
                        null,
                        state.inactivePlayerIds(),
                        nextIsAway
                );
                return GameStepResult.runningWithToast(
                        skipped,
                        offenderNick + " 暂离超过 20 秒，已自动跳过回合",
                        nextDeadline
                );
            }

            State finished = new State(
                    Phase.OVERFLOWED,
                    state.turnOrder(),
                    state.nicknames(),
                    offenderId,
                    state.currentLevel(),
                    state.secretThreshold(),
                    false,
                    0L,
                    state.turnDeadlineMs(),
                    state.history(),
                    offenderId,
                    state.inactivePlayerIds(),
                    state.turnAwayExtended()
            );
            DrinkPenaltyEvent penalty = DrinkPenaltyEvent.fromGame(
                    GAME_ID,
                    offenderId,
                    previousPourer(state),
                    1.0,
                    "轮到倒酒超时未操作"
            );
            return GameStepResult.finish(finished, offenderNick + " 超时未倒酒，罚喝 1 杯", List.of(penalty));
        }

        return new GameStepResult<>(state, false, false, null, List.of(), null, Instant.ofEpochMilli(state.turnDeadlineMs()));
    }

    @Override
    public GameStepResult<State> onPlayerPresenceChanged(
            State state,
            GameContext ctx,
            String playerId,
            boolean activelyOnline,
            Instant now
    ) {
        if (state.phase() != Phase.POURING || !state.turnOrder().contains(playerId)) {
            return GameStepResult.unchanged(state);
        }
        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        boolean changed = activelyOnline ? nextInactive.remove(playerId) : nextInactive.add(playerId);
        if (!changed) {
            return GameStepResult.unchanged(state);
        }

        boolean nextPouring = state.pouring();
        long nextPourStart = state.pourStartedAtMs();
        long nextDeadlineMs = state.turnDeadlineMs();
        boolean nextExtended = state.turnAwayExtended();

        if (!activelyOnline && playerId.equals(state.currentTurnPlayerId())) {
            // 切后台时若正按住注酒，取消未完成的按压态，避免切走接电话时在口袋里自动溢出
            nextPouring = false;
            nextPourStart = 0L;
            if (!state.turnAwayExtended()) {
                nextDeadlineMs = now.plusSeconds(AWAY_TURN_TIMEOUT_SECONDS).toEpochMilli();
                nextExtended = true;
            }
        }

        State updated = new State(
                Phase.POURING,
                state.turnOrder(),
                state.nicknames(),
                state.currentTurnPlayerId(),
                state.currentLevel(),
                state.secretThreshold(),
                nextPouring,
                nextPourStart,
                nextDeadlineMs,
                state.history(),
                state.loserPlayerId(),
                nextInactive,
                nextExtended
        );
        return GameStepResult.running(updated, computeNextWakeup(updated, now.toEpochMilli()));
    }

    @Override
    public GameStepResult<State> onPlayerLeft(State state, GameContext ctx, String playerId, Instant now) {
        if (state.phase() != Phase.POURING || !state.turnOrder().contains(playerId)) {
            return GameStepResult.unchanged(state);
        }

        int oldIdx = state.turnOrder().indexOf(playerId);
        List<String> nextOrder = new ArrayList<>(state.turnOrder());
        nextOrder.remove(playerId);
        Map<String, String> nextNicks = new LinkedHashMap<>(state.nicknames());
        nextNicks.remove(playerId);
        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        nextInactive.remove(playerId);

        if (nextOrder.size() < 2) {
            State ended = new State(
                    Phase.OVERFLOWED,
                    nextOrder,
                    nextNicks,
                    nextOrder.isEmpty() ? null : nextOrder.getFirst(),
                    state.currentLevel(),
                    state.secretThreshold(),
                    false,
                    0L,
                    state.turnDeadlineMs(),
                    state.history(),
                    null,
                    nextInactive,
                    false
            );
            return GameStepResult.finish(ended, "在线人数不足 2 人，本局结束", List.of());
        }

        boolean wasTurn = playerId.equals(state.currentTurnPlayerId());
        String nextTurn = wasTurn ? nextOrder.get(oldIdx % nextOrder.size()) : state.currentTurnPlayerId();
        boolean nextAway = nextInactive.contains(nextTurn);
        long nextDeadline = wasTurn
                ? now.plusSeconds(nextAway ? AWAY_TURN_TIMEOUT_SECONDS : TURN_TIMEOUT_SECONDS).toEpochMilli()
                : state.turnDeadlineMs();
        boolean nextExtended = wasTurn ? nextAway : state.turnAwayExtended();

        State updated = new State(
                Phase.POURING,
                nextOrder,
                nextNicks,
                nextTurn,
                state.currentLevel(),
                state.secretThreshold(),
                wasTurn ? false : state.pouring(),
                wasTurn ? 0L : state.pourStartedAtMs(),
                nextDeadline,
                state.history(),
                null,
                nextInactive,
                nextExtended
        );
        return GameStepResult.running(updated, computeNextWakeup(updated, now.toEpochMilli()));
    }

    @Override
    public boolean supportsSkipTurn() {
        return true;
    }

    @Override
    public boolean isParticipant(State state, String playerId) {
        return playerId != null && state.turnOrder().contains(playerId);
    }

    @Override
    public GameStepResult<State> onHostSkipTurn(State state, GameContext ctx, Instant now) {
        if (state.phase() != Phase.POURING || state.turnOrder().size() < 2) {
            return GameStepResult.unchanged(state);
        }
        String skippedId = state.currentTurnPlayerId();
        String skippedNick = state.nicknames().getOrDefault(skippedId, "当前玩家");
        String nextPlayer = pickNextTurnPlayer(state.turnOrder(), skippedId, state.inactivePlayerIds());
        boolean nextIsAway = state.inactivePlayerIds().contains(nextPlayer);
        Instant nextDeadline = now.plusSeconds(nextIsAway ? AWAY_TURN_TIMEOUT_SECONDS : TURN_TIMEOUT_SECONDS);
        State skipped = new State(
                Phase.POURING,
                state.turnOrder(),
                state.nicknames(),
                nextPlayer,
                state.currentLevel(),
                state.secretThreshold(),
                false,
                0L,
                nextDeadline.toEpochMilli(),
                state.history(),
                null,
                state.inactivePlayerIds(),
                nextIsAway
        );
        return GameStepResult.runningWithToast(
                skipped,
                "房主跳过了 " + skippedNick + " 的回合",
                nextDeadline
        );
    }

    /**
     * 视角隔离：倒酒进行阶段绝不暴露 secretThreshold（隐藏溢出线），仅在溢出结算后揭晓！
     */
    @Override
    public Object buildPlayerView(State state, String viewerPlayerId) {
        boolean isFinished = state.phase() == Phase.OVERFLOWED;
        return new PlayerView(
                state.phase().name(),
                state.currentTurnPlayerId(),
                state.nicknames().getOrDefault(state.currentTurnPlayerId(), ""),
                viewerPlayerId != null && viewerPlayerId.equals(state.currentTurnPlayerId()),
                state.currentLevel(),
                MIN_THRESHOLD,
                POUR_RATE_PER_SEC,
                state.pouring(),
                state.turnDeadlineMs(),
                state.history(),
                isFinished ? state.secretThreshold() : null,
                state.loserPlayerId(),
                state.loserPlayerId() != null ? state.nicknames().get(state.loserPlayerId()) : null
        );
    }

    @Override
    public Object buildScreenView(State state) {
        boolean isFinished = state.phase() == Phase.OVERFLOWED;
        return new ScreenView(
                state.phase().name(),
                state.currentTurnPlayerId(),
                state.nicknames().getOrDefault(state.currentTurnPlayerId(), ""),
                state.currentLevel(),
                MIN_THRESHOLD,
                POUR_RATE_PER_SEC,
                state.pouring(),
                state.turnDeadlineMs(),
                state.history(),
                isFinished ? state.secretThreshold() : null,
                state.loserPlayerId(),
                state.loserPlayerId() != null ? state.nicknames().get(state.loserPlayerId()) : null
        );
    }

    private GameStepResult<State> handleStartPour(State state, Instant now) {
        if (state.pouring()) {
            return GameStepResult.unchanged(state);
        }
        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        nextInactive.remove(state.currentTurnPlayerId());
        State updated = new State(
                Phase.POURING,
                state.turnOrder(),
                state.nicknames(),
                state.currentTurnPlayerId(),
                state.currentLevel(),
                state.secretThreshold(),
                true,
                now.toEpochMilli(),
                state.turnDeadlineMs(),
                state.history(),
                null,
                nextInactive,
                state.turnAwayExtended()
        );
        return GameStepResult.running(updated, computeNextWakeup(updated, now.toEpochMilli()));
    }

    private GameStepResult<State> handleFinishPour(State state, PlayerAction action, Instant now) {
        long nowMs = now.toEpochMilli();
        long reportedHoldMs = action.getLong("holdMs", -1L);
        long effectiveHoldMs;

        if (state.pouring()) {
            long serverElapsed = Math.max(50L, nowMs - state.pourStartedAtMs());
            if (reportedHoldMs > 0) {
                // 允许客户端上报真实按压毫秒，但限制在服务端观测时间合理窗口内防作弊
                long minAllowed = Math.max(50L, serverElapsed - 600L);
                long maxAllowed = serverElapsed + 400L;
                effectiveHoldMs = Math.clamp(reportedHoldMs, minAllowed, maxAllowed);
            } else {
                effectiveHoldMs = serverElapsed;
            }
        } else {
            if (reportedHoldMs < 0) {
                throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "缺少按压时长 holdMs");
            }
            effectiveHoldMs = Math.clamp(reportedHoldMs, 50L, 5_000L);
        }

        int added = computePourAmount(effectiveHoldMs);
        int newLevel = state.currentLevel() + added;

        if (newLevel >= state.secretThreshold()) {
            return triggerOverflow(state, action.playerId(), added);
        }

        List<PourRecord> nextHistory = new ArrayList<>(state.history());
        nextHistory.add(new PourRecord(
                action.playerId(),
                state.nicknames().get(action.playerId()),
                added,
                newLevel
        ));

        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        nextInactive.remove(action.playerId());
        int idx = state.turnOrder().indexOf(action.playerId());
        String nextPlayer = state.turnOrder().get((idx + 1) % state.turnOrder().size());
        boolean nextIsAway = nextInactive.contains(nextPlayer);
        Instant nextDeadline = now.plusSeconds(nextIsAway ? AWAY_TURN_TIMEOUT_SECONDS : TURN_TIMEOUT_SECONDS);

        State updated = new State(
                Phase.POURING,
                state.turnOrder(),
                state.nicknames(),
                nextPlayer,
                newLevel,
                state.secretThreshold(),
                false,
                0L,
                nextDeadline.toEpochMilli(),
                nextHistory,
                null,
                nextInactive,
                nextIsAway
        );
        return GameStepResult.running(updated, nextDeadline);
    }

    private GameStepResult<State> triggerOverflow(State state, String loserId, int addedUnits) {
        int finalLevel = state.currentLevel() + addedUnits;
        String loserNick = state.nicknames().getOrDefault(loserId, "玩家");

        List<PourRecord> nextHistory = new ArrayList<>(state.history());
        nextHistory.add(new PourRecord(loserId, loserNick, addedUnits, finalLevel));

        State finished = new State(
                Phase.OVERFLOWED,
                state.turnOrder(),
                state.nicknames(),
                loserId,
                finalLevel,
                state.secretThreshold(),
                false,
                0L,
                state.turnDeadlineMs(),
                nextHistory,
                loserId
        );

        boolean highEdge = state.secretThreshold() >= 88;
        double cups = highEdge ? 1.5 : 1.0;
        String reason = String.format(
                "注入 +%d 至 %d（溢出线 %d%s）",
                addedUnits, finalLevel, state.secretThreshold(),
                highEdge ? " · 高水位基础1.5杯" : ""
        );
        DrinkPenaltyEvent penalty = DrinkPenaltyEvent.fromGame(
                GAME_ID,
                loserId,
                previousPourer(state),
                cups,
                reason
        );
        String summary = String.format("%s 把酒杯倒溢了（溢出线 %d）", loserNick, state.secretThreshold());
        return GameStepResult.finish(finished, summary, List.of(penalty));
    }

    private static int computePourAmount(long holdMs) {
        int raw = (int) Math.round((holdMs / 1000.0) * POUR_RATE_PER_SEC);
        return Math.max(MIN_POUR_UNITS, raw);
    }

    /** 下一次唤醒时间：倒酒中取“预计溢出”与“回合截止”的较早者，且绝不返回已经过去的时间。 */
    private static Instant computeNextWakeup(State state, long nowMs) {
        long target;
        if (!state.pouring()) {
            target = state.turnDeadlineMs();
        } else {
            int remainingUnits = Math.max(1, state.secretThreshold() - state.currentLevel());
            long msToOverflow = (long) Math.ceil((remainingUnits / POUR_RATE_PER_SEC) * 1000.0) + NETWORK_GRACE_MS;
            long explodeAt = state.pourStartedAtMs() + msToOverflow;
            target = Math.min(explodeAt, state.turnDeadlineMs());
        }
        return Instant.ofEpochMilli(Math.max(target, nowMs + 50L));
    }

    private static String previousPourer(State state) {
        return state.history().isEmpty() ? null : state.history().getLast().playerId();
    }

    private static String pickNextTurnPlayer(List<String> turnOrder, String currentId, Set<String> inactiveIds) {
        int size = turnOrder.size();
        int idx = Math.max(0, turnOrder.indexOf(currentId));
        for (int step = 1; step < size; step++) {
            String candidate = turnOrder.get((idx + step) % size);
            if (!inactiveIds.contains(candidate)) {
                return candidate;
            }
        }
        return turnOrder.get((idx + 1) % size);
    }

    public enum Phase {
        POURING,
        OVERFLOWED
    }

    public record PourRecord(
            String playerId,
            String nickname,
            int addedUnits,
            int afterLevel
    ) {
    }

    public record State(
            Phase phase,
            List<String> turnOrder,
            Map<String, String> nicknames,
            String currentTurnPlayerId,
            int currentLevel,
            int secretThreshold,
            boolean pouring,
            long pourStartedAtMs,
            long turnDeadlineMs,
            List<PourRecord> history,
            String loserPlayerId,
            Set<String> inactivePlayerIds,
            boolean turnAwayExtended
    ) {
        public State(
                Phase phase,
                List<String> turnOrder,
                Map<String, String> nicknames,
                String currentTurnPlayerId,
                int currentLevel,
                int secretThreshold,
                boolean pouring,
                long pourStartedAtMs,
                long turnDeadlineMs,
                List<PourRecord> history,
                String loserPlayerId
        ) {
            this(phase, turnOrder, nicknames, currentTurnPlayerId, currentLevel, secretThreshold,
                    pouring, pourStartedAtMs, turnDeadlineMs, history, loserPlayerId, Set.of(), false);
        }

        public State {
            turnOrder = List.copyOf(turnOrder);
            nicknames = Map.copyOf(nicknames);
            history = List.copyOf(history);
            inactivePlayerIds = inactivePlayerIds == null ? Set.of() : Set.copyOf(inactivePlayerIds);
        }
    }

    public record PlayerView(
            String phase,
            String currentTurnPlayerId,
            String currentTurnNickname,
            boolean isMyTurn,
            int currentLevel,
            int dangerZoneStart,
            double pourRatePerSec,
            boolean pouring,
            long turnDeadlineMs,
            List<PourRecord> history,
            Integer revealedThreshold,
            String loserPlayerId,
            String loserNickname
    ) {
    }

    public record ScreenView(
            String phase,
            String currentTurnPlayerId,
            String currentTurnNickname,
            int currentLevel,
            int dangerZoneStart,
            double pourRatePerSec,
            boolean pouring,
            long turnDeadlineMs,
            List<PourRecord> history,
            Integer revealedThreshold,
            String loserPlayerId,
            String loserNickname
    ) {
    }
}
