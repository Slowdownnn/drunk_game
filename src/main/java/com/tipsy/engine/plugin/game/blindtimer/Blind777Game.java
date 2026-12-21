package com.tipsy.engine.plugin.game.blindtimer;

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

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
@GameMeta(
        id = Blind777Game.GAME_ID,
        name = "盲测 7.77 秒",
        shortRule = "按住按钮开始读秒，2秒后黑屏盲猜，在最接近 7.77 秒时松手！偏差最大的人喝酒！",
        minPlayers = 2,
        maxPlayers = 12,
        pace = PaceTag.FAST_WARMUP,
        intensity = IntensityLevel.MILD
)
public class Blind777Game implements MiniGame<Blind777Game.State> {

    public static final String GAME_ID = "blind_777";
    public static final long TARGET_MS = 7_770L;
    public static final long ROUND_TIMEOUT_SECONDS = 25L;
    private static final long TIMEOUT_DIFF_PENALTY_MS = 99_999L;

    @Override
    public GameStepResult<State> onStart(GameContext ctx, List<PlayerRef> players, Instant now) {
        Map<String, String> activePlayers = new LinkedHashMap<>();
        for (PlayerRef p : players) {
            activePlayers.put(p.playerId(), p.nickname());
        }
        Instant deadline = now.plusSeconds(ROUND_TIMEOUT_SECONDS);
        State initial = new State(
                Phase.RUNNING,
                now.toEpochMilli(),
                deadline.toEpochMilli(),
                activePlayers,
                Map.of(),
                List.of()
        );
        return GameStepResult.running(initial, deadline);
    }

    @Override
    public GameStepResult<State> onAction(State state, GameContext ctx, PlayerAction action, Instant now) {
        if (state.phase() != Phase.RUNNING) {
            throw new TipsyException(ErrorCode.INVALID_STAGE, "本局已结束结算");
        }
        if (!state.activePlayers().containsKey(action.playerId())) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "你不在本局参赛名单中");
        }
        if (!"SUBMIT_TIME".equalsIgnoreCase(action.actionType())) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "不支持的动作: " + action.actionType());
        }
        if (state.submissions().containsKey(action.playerId())) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "你已经锁定成绩啦，等待其他人松手");
        }

        long elapsedMs = action.getLong("elapsedMs", -1L);
        long maxAllowedMs = Math.max(25_000L, (now.toEpochMilli() - state.startedAtMs()) + 3_000L);
        if (elapsedMs < 100L || elapsedMs > maxAllowedMs) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "按键时长异常（需按住至少 0.1 秒）");
        }

        Map<String, Long> nextSubmissions = new LinkedHashMap<>(state.submissions());
        nextSubmissions.put(action.playerId(), elapsedMs);

        State updated = new State(
                Phase.RUNNING,
                state.startedAtMs(),
                state.deadlineMs(),
                state.activePlayers(),
                nextSubmissions,
                List.of()
        );

        if (nextSubmissions.size() >= state.activePlayers().size()) {
            return settleRound(updated);
        }
        return GameStepResult.running(updated, Instant.ofEpochMilli(state.deadlineMs()));
    }

    @Override
    public GameStepResult<State> onTick(State state, GameContext ctx, Instant now) {
        if (state.phase() != Phase.RUNNING) {
            return GameStepResult.unchanged(state);
        }
        if (now.toEpochMilli() >= state.deadlineMs()) {
            return settleRound(state);
        }
        return new GameStepResult<>(
                state,
                false,
                false,
                null,
                List.of(),
                null,
                Instant.ofEpochMilli(state.deadlineMs())
        );
    }

    @Override
    public GameStepResult<State> onPlayerLeft(State state, GameContext ctx, String playerId, Instant now) {
        if (state.phase() != Phase.RUNNING || !state.activePlayers().containsKey(playerId)) {
            return GameStepResult.unchanged(state);
        }
        Map<String, String> remaining = new LinkedHashMap<>(state.activePlayers());
        remaining.remove(playerId);
        Map<String, Long> nextSubs = new LinkedHashMap<>(state.submissions());
        nextSubs.remove(playerId);

        State updated = new State(
                state.phase(),
                state.startedAtMs(),
                state.deadlineMs(),
                remaining,
                nextSubs,
                state.rankings()
        );

        if (remaining.size() < 2) {
            State ended = new State(Phase.FINISHED, state.startedAtMs(), state.deadlineMs(), remaining, nextSubs, List.of());
            return GameStepResult.finish(ended, "在线人数不足 2 人，本局提前结束", List.of());
        }
        if (nextSubs.size() >= remaining.size()) {
            return settleRound(updated);
        }
        return GameStepResult.running(updated, Instant.ofEpochMilli(state.deadlineMs()));
    }

    @Override
    public boolean isParticipant(State state, String playerId) {
        return playerId != null && state.activePlayers().containsKey(playerId);
    }

    @Override
    public Object buildPlayerView(State state, String viewerPlayerId) {
        Long mySubmission = state.submissions().get(viewerPlayerId);
        boolean isFinished = state.phase() == Phase.FINISHED;
        return new PlayerView(
                state.phase().name(),
                TARGET_MS,
                state.deadlineMs(),
                state.activePlayers().size(),
                List.copyOf(state.submissions().keySet()),
                mySubmission != null,
                mySubmission,
                isFinished ? state.rankings() : List.of()
        );
    }

    @Override
    public Object buildScreenView(State state) {
        boolean isFinished = state.phase() == Phase.FINISHED;
        return new ScreenView(
                state.phase().name(),
                TARGET_MS,
                state.deadlineMs(),
                state.activePlayers().size(),
                List.copyOf(state.submissions().keySet()),
                isFinished ? state.rankings() : List.of()
        );
    }

    private GameStepResult<State> settleRound(State state) {
        List<RankEntry> rankings = new ArrayList<>();
        boolean godlikeHit = false;

        for (Map.Entry<String, String> entry : state.activePlayers().entrySet()) {
            String pid = entry.getKey();
            String nick = entry.getValue();
            Long elapsed = state.submissions().get(pid);
            if (elapsed == null) {
                rankings.add(new RankEntry(pid, nick, null, TIMEOUT_DIFF_PENALTY_MS, true, false));
            } else {
                long diff = Math.abs(elapsed - TARGET_MS);
                if (diff <= 50L) {
                    godlikeHit = true;
                }
                rankings.add(new RankEntry(pid, nick, elapsed, diff, false, diff <= 50L));
            }
        }

        rankings.sort(Comparator.comparingLong(RankEntry::diffMs));

        long worstDiff = rankings.isEmpty() ? 0L : rankings.getLast().diffMs();
        double penaltyCups = godlikeHit ? 1.5 : 1.0;
        String bestPlayerId = rankings.isEmpty() ? null : rankings.getFirst().playerId();

        // 全员提交且偏差完全并列（含全员神准命中 7.77s）：并列本身是最高光时刻，不应任何人受罚
        boolean allTimedOut = !rankings.isEmpty() && rankings.stream().allMatch(RankEntry::timedOut);
        boolean allTiedBySubmission = !allTimedOut && !rankings.isEmpty()
                && rankings.stream().noneMatch(RankEntry::timedOut)
                && rankings.getFirst().diffMs() == worstDiff;

        List<DrinkPenaltyEvent> penalties = new ArrayList<>();
        List<String> loserNames = new ArrayList<>();

        if (!allTiedBySubmission && (worstDiff > 0 || rankings.size() > 1)) {
            for (RankEntry r : rankings) {
                if (r.diffMs() == worstDiff) {
                    loserNames.add(r.nickname());
                    String reason = r.timedOut()
                            ? "超时未松手"
                            : String.format("按出 %.2fs · 差 %.2fs%s",
                                    r.elapsedMs() / 1000.0,
                                    r.diffMs() / 1000.0,
                                    godlikeHit ? "（神准局基础1.5杯）" : "");
                    penalties.add(DrinkPenaltyEvent.fromGame(GAME_ID, r.playerId(), bestPlayerId, penaltyCups, reason));
                }
            }
        }

        RankEntry winner = rankings.getFirst();
        String summary;
        if (allTiedBySubmission) {
            summary = String.format("全员并列（%.2fs）· 无人受罚，这杯免了！",
                    rankings.getFirst().elapsedMs() / 1000.0);
        } else {
            String winnerNote = winner.timedOut()
                    ? "全员睡着超时！"
                    : String.format("最准：%s（%.2fs）", winner.nickname(), winner.elapsedMs() / 1000.0);
            summary = String.format("%s｜最离谱：%s 罚酒！", winnerNote, String.join("、", loserNames));
        }

        State finishedState = new State(
                Phase.FINISHED,
                state.startedAtMs(),
                state.deadlineMs(),
                state.activePlayers(),
                state.submissions(),
                rankings
        );
        return GameStepResult.finish(finishedState, summary, penalties);
    }

    public enum Phase {
        RUNNING,
        FINISHED
    }

    public record RankEntry(
            String playerId,
            String nickname,
            Long elapsedMs,
            long diffMs,
            boolean timedOut,
            boolean godlike
    ) {
    }

    public record State(
            Phase phase,
            long startedAtMs,
            long deadlineMs,
            Map<String, String> activePlayers,
            Map<String, Long> submissions,
            List<RankEntry> rankings
    ) {
        public State {
            activePlayers = Map.copyOf(activePlayers);
            submissions = Map.copyOf(submissions);
            rankings = List.copyOf(rankings);
        }
    }

    public record PlayerView(
            String phase,
            long targetMs,
            long deadlineMs,
            int totalPlayers,
            List<String> submittedPlayerIds,
            boolean hasSubmitted,
            Long myElapsedMs,
            List<RankEntry> rankings
    ) {
    }

    public record ScreenView(
            String phase,
            long targetMs,
            long deadlineMs,
            int totalPlayers,
            List<String> submittedPlayerIds,
            List<RankEntry> rankings
    ) {
    }
}
