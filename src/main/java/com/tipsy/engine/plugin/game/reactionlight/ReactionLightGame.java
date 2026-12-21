package com.tipsy.engine.plugin.game.reactionlight;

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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
@GameMeta(
        id = ReactionLightGame.GAME_ID,
        name = "真假变绿抢按",
        shortRule = "盯紧屏幕！橙色假动作千万别按（抢跑直接喝），真正变绿瞬间全场抢按，最慢的人受罚。",
        minPlayers = 2,
        maxPlayers = 12,
        pace = PaceTag.FAST_WARMUP,
        intensity = IntensityLevel.MILD
)
public class ReactionLightGame implements MiniGame<ReactionLightGame.State> {

    public static final String GAME_ID = "reaction_light";
    public static final long GREEN_WINDOW_MS = 6_000L;
    private static final long TIMEOUT_REACTION_MS = 99_999L;

    @Override
    public GameStepResult<State> onStart(GameContext ctx, List<PlayerRef> players, Instant now) {
        Map<String, String> active = new LinkedHashMap<>();
        for (PlayerRef p : players) {
            active.put(p.playerId(), p.nickname());
        }

        long startMs = now.toEpochMilli();
        boolean hasFake = ctx.random().nextInt(100) < 68;
        long fakeStartMs = hasFake ? startMs + 1_400L + ctx.random().nextLong(1_100L) : -1L;
        long fakeEndMs = hasFake ? fakeStartMs + 750L : -1L;
        long greenAtMs = hasFake
                ? fakeEndMs + 1_100L + ctx.random().nextLong(2_200L)
                : startMs + 2_200L + ctx.random().nextLong(2_800L);
        long deadlineMs = greenAtMs + GREEN_WINDOW_MS;

        State state = new State(
                Signal.RED_WAIT,
                active,
                startMs,
                fakeStartMs,
                fakeEndMs,
                greenAtMs,
                deadlineMs,
                Set.of(),
                Map.of(),
                List.of()
        );
        return GameStepResult.running(state, nextWakeup(state, startMs));
    }

    @Override
    public GameStepResult<State> onAction(State state, GameContext ctx, PlayerAction action, Instant now) {
        if (state.signal() == Signal.FINISHED) {
            throw new TipsyException(ErrorCode.INVALID_STAGE, "本局已结算");
        }
        if (!"TAP".equalsIgnoreCase(action.actionType())) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "不支持的操作: " + action.actionType());
        }
        String pid = action.playerId();
        if (!state.activePlayers().containsKey(pid)) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "你不在本局名单中");
        }
        if (state.falseStartIds().contains(pid) || state.reactions().containsKey(pid)) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "你本局已经按过啦");
        }

        long nowMs = now.toEpochMilli();

        // 变绿前抢跑！
        if (nowMs < state.greenAtMs() && state.signal() != Signal.GREEN_GO) {
            Set<String> nextFalse = new LinkedHashSet<>(state.falseStartIds());
            nextFalse.add(pid);

            State updated = new State(
                    state.signal(),
                    state.activePlayers(),
                    state.startedAtMs(),
                    state.fakeStartMs(),
                    state.fakeEndMs(),
                    state.greenAtMs(),
                    state.deadlineMs(),
                    nextFalse,
                    state.reactions(),
                    List.of()
            );

            if (nextFalse.size() + state.reactions().size() >= state.activePlayers().size()) {
                return settleRound(updated);
            }
            String nick = state.activePlayers().get(pid);
            return GameStepResult.runningWithToast(updated, nick + " 心急抢跑中招！其余人继续等绿灯", nextWakeup(updated, nowMs));
        }

        // 合法绿灯点击
        long serverDelta = Math.max(50L, nowMs - state.greenAtMs());
        long clientReported = action.getLong("reactionMs", -1L);
        // 客户端上报值不得显著小于服务端实测间隔（留 600ms 网络/render 余量），
        // 否则等很久后才点击却上报极小值的伪造数据包可以必胜
        long minAllowed = Math.max(50L, serverDelta - 600L);
        long finalReactionMs = clientReported > 0
                ? Math.clamp(clientReported, minAllowed, serverDelta + 250L)
                : serverDelta;

        Map<String, Long> nextReactions = new LinkedHashMap<>(state.reactions());
        nextReactions.put(pid, finalReactionMs);

        State updated = new State(
                Signal.GREEN_GO,
                state.activePlayers(),
                state.startedAtMs(),
                state.fakeStartMs(),
                state.fakeEndMs(),
                state.greenAtMs(),
                state.deadlineMs(),
                state.falseStartIds(),
                nextReactions,
                List.of()
        );

        if (state.falseStartIds().size() + nextReactions.size() >= state.activePlayers().size()) {
            return settleRound(updated);
        }
        return GameStepResult.running(updated, Instant.ofEpochMilli(state.deadlineMs()));
    }

    @Override
    public GameStepResult<State> onTick(State state, GameContext ctx, Instant now) {
        if (state.signal() == Signal.FINISHED) {
            return GameStepResult.unchanged(state);
        }
        long nowMs = now.toEpochMilli();
        if (nowMs >= state.deadlineMs()) {
            return settleRound(state);
        }

        Signal expected = computeSignalAt(state, nowMs);
        Instant wakeup = nextWakeup(state, nowMs);
        if (expected != state.signal()) {
            State transitioned = new State(
                    expected,
                    state.activePlayers(),
                    state.startedAtMs(),
                    state.fakeStartMs(),
                    state.fakeEndMs(),
                    state.greenAtMs(),
                    state.deadlineMs(),
                    state.falseStartIds(),
                    state.reactions(),
                    List.of()
            );
            return GameStepResult.running(transitioned, wakeup);
        }
        return new GameStepResult<>(state, false, false, null, List.of(), null, wakeup);
    }

    @Override
    public GameStepResult<State> onPlayerLeft(State state, GameContext ctx, String playerId, Instant now) {
        if (state.signal() == Signal.FINISHED || !state.activePlayers().containsKey(playerId)) {
            return GameStepResult.unchanged(state);
        }
        Map<String, String> remaining = new LinkedHashMap<>(state.activePlayers());
        remaining.remove(playerId);
        Set<String> nextFalse = new LinkedHashSet<>(state.falseStartIds());
        nextFalse.remove(playerId);
        Map<String, Long> nextReactions = new LinkedHashMap<>(state.reactions());
        nextReactions.remove(playerId);

        State updated = new State(
                state.signal(),
                remaining,
                state.startedAtMs(),
                state.fakeStartMs(),
                state.fakeEndMs(),
                state.greenAtMs(),
                state.deadlineMs(),
                nextFalse,
                nextReactions,
                List.of()
        );

        if (remaining.size() < 2) {
            State ended = new State(Signal.FINISHED, remaining, state.startedAtMs(), state.fakeStartMs(),
                    state.fakeEndMs(), state.greenAtMs(), state.deadlineMs(), nextFalse, nextReactions, List.of());
            return GameStepResult.finish(ended, "人数不足 2 人，本局取消", List.of());
        }
        if (nextFalse.size() + nextReactions.size() >= remaining.size()) {
            return settleRound(updated);
        }
        return GameStepResult.running(updated, nextWakeup(updated, now.toEpochMilli()));
    }

    @Override
    public boolean isParticipant(State state, String playerId) {
        return playerId != null && state.activePlayers().containsKey(playerId);
    }

    /**
     * 视角隔离：严禁暴露 fakeStartMs、fakeEndMs 与 greenAtMs 未来时间戳！
     */
    @Override
    public Object buildPlayerView(State state, String viewerPlayerId) {
        boolean isFalse = viewerPlayerId != null && state.falseStartIds().contains(viewerPlayerId);
        Long myReaction = viewerPlayerId != null ? state.reactions().get(viewerPlayerId) : null;
        String myStatus = isFalse ? "FALSE_START" : (myReaction != null ? "TAPPED" : "READY");
        return new PlayerView(
                state.signal().name(),
                state.activePlayers().size(),
                List.copyOf(state.falseStartIds()),
                List.copyOf(state.reactions().keySet()),
                myStatus,
                myReaction,
                state.signal() == Signal.FINISHED ? state.rankings() : List.of()
        );
    }

    @Override
    public Object buildScreenView(State state) {
        return new ScreenView(
                state.signal().name(),
                state.activePlayers().size(),
                List.copyOf(state.falseStartIds()),
                List.copyOf(state.reactions().keySet()),
                state.signal() == Signal.FINISHED ? state.rankings() : List.of()
        );
    }

    private GameStepResult<State> settleRound(State state) {
        List<RankRow> validRacers = new ArrayList<>();
        List<RankRow> falseStarters = new ArrayList<>();
        List<DrinkPenaltyEvent> penalties = new ArrayList<>();
        List<String> loserNames = new ArrayList<>();

        for (Map.Entry<String, String> entry : state.activePlayers().entrySet()) {
            String pid = entry.getKey();
            String nick = entry.getValue();
            if (state.falseStartIds().contains(pid)) {
                falseStarters.add(new RankRow(pid, nick, null, "FALSE_START"));
                loserNames.add(nick);
                penalties.add(DrinkPenaltyEvent.fromGame(GAME_ID, pid, null, 1.0, "变绿前抢跑"));
            } else {
                Long ms = state.reactions().get(pid);
                if (ms != null) {
                    validRacers.add(new RankRow(pid, nick, ms, "OK"));
                } else {
                    validRacers.add(new RankRow(pid, nick, TIMEOUT_REACTION_MS, "TIMEOUT"));
                }
            }
        }

        validRacers.sort(Comparator.comparingLong(r -> r.reactionMs() != null ? r.reactionMs() : TIMEOUT_REACTION_MS));
        String fastestPlayerId = (!validRacers.isEmpty() && "OK".equals(validRacers.getFirst().status()))
                ? validRacers.getFirst().playerId() : null;

        // 若有至少 2 人正常等到了绿灯（或有人绿灯超时没按），则最慢者也受罚
        if (!validRacers.isEmpty()) {
            RankRow slowest = validRacers.getLast();
            boolean timedOut = "TIMEOUT".equals(slowest.status());
            if (timedOut || validRacers.size() >= 2) {
                long worstMs = slowest.reactionMs();
                double slowCups = falseStarters.isEmpty() ? 1.0 : 0.5;
                for (RankRow r : validRacers) {
                    if (r.reactionMs() == worstMs) {
                        loserNames.add(r.nickname());
                        String reason = "TIMEOUT".equals(r.status())
                                ? "超时未按"
                                : String.format("反应最慢 · %d ms", r.reactionMs());
                        penalties.add(DrinkPenaltyEvent.fromGame(GAME_ID, r.playerId(), fastestPlayerId, slowCups, reason));
                    }
                }
            }
        }

        List<RankRow> allRanks = new ArrayList<>(validRacers);
        allRanks.addAll(falseStarters);

        State finished = new State(
                Signal.FINISHED,
                state.activePlayers(),
                state.startedAtMs(),
                state.fakeStartMs(),
                state.fakeEndMs(),
                state.greenAtMs(),
                state.deadlineMs(),
                state.falseStartIds(),
                state.reactions(),
                allRanks
        );

        String summary = loserNames.isEmpty()
                ? "本局无人受罚"
                : "受罚：" + String.join("、", loserNames);
        return GameStepResult.finish(finished, summary, penalties);
    }

    private static Signal computeSignalAt(State state, long nowMs) {
        if (nowMs >= state.greenAtMs()) {
            return Signal.GREEN_GO;
        }
        if (state.fakeStartMs() > 0 && nowMs >= state.fakeStartMs() && nowMs < state.fakeEndMs()) {
            return Signal.AMBER_FAKE;
        }
        return Signal.RED_WAIT;
    }

    private static Instant nextWakeup(State state, long nowMs) {
        if (state.fakeStartMs() > 0 && nowMs < state.fakeStartMs()) {
            return Instant.ofEpochMilli(state.fakeStartMs());
        }
        if (state.fakeEndMs() > 0 && nowMs < state.fakeEndMs()) {
            return Instant.ofEpochMilli(state.fakeEndMs());
        }
        if (nowMs < state.greenAtMs()) {
            return Instant.ofEpochMilli(state.greenAtMs());
        }
        return Instant.ofEpochMilli(state.deadlineMs());
    }

    public enum Signal {
        RED_WAIT,
        AMBER_FAKE,
        GREEN_GO,
        FINISHED
    }

    public record RankRow(
            String playerId,
            String nickname,
            Long reactionMs,
            String status
    ) {
    }

    public record State(
            Signal signal,
            Map<String, String> activePlayers,
            long startedAtMs,
            long fakeStartMs,
            long fakeEndMs,
            long greenAtMs,
            long deadlineMs,
            Set<String> falseStartIds,
            Map<String, Long> reactions,
            List<RankRow> rankings
    ) {
        public State {
            activePlayers = Map.copyOf(activePlayers);
            falseStartIds = Set.copyOf(falseStartIds);
            reactions = Map.copyOf(reactions);
            rankings = List.copyOf(rankings);
        }
    }

    public record PlayerView(
            String signal,
            int totalPlayers,
            List<String> falseStartedPlayerIds,
            List<String> tappedPlayerIds,
            String myStatus,
            Long myReactionMs,
            List<RankRow> rankings
    ) {
    }

    public record ScreenView(
            String signal,
            int totalPlayers,
            List<String> falseStartedPlayerIds,
            List<String> tappedPlayerIds,
            List<RankRow> rankings
    ) {
    }
}
