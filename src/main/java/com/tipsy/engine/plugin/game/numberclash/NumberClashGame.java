package com.tipsy.engine.plugin.game.numberclash;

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
        id = NumberClashGame.GAME_ID,
        name = "撞号翻车",
        shortRule = "暗选一个数字，可比手势互相忽悠！亮牌后撞号的人全喝；若全员零撞号，选最小数字最怂的人独喝！",
        minPlayers = 3,
        maxPlayers = 12,
        pace = PaceTag.LIGHT_STRATEGY,
        intensity = IntensityLevel.MILD
)
public class NumberClashGame implements MiniGame<NumberClashGame.State> {

    public static final String GAME_ID = "number_clash";
    public static final long PICK_TIMEOUT_SECONDS = 20L;

    @Override
    public GameStepResult<State> onStart(GameContext ctx, List<PlayerRef> players, Instant now) {
        Map<String, String> active = new LinkedHashMap<>();
        Set<String> inactive = new LinkedHashSet<>();
        for (PlayerRef p : players) {
            active.put(p.playerId(), p.nickname());
            if (!p.activelyOnline()) {
                inactive.add(p.playerId());
            }
        }
        int maxNumber = computeMaxNumber(active.size());
        Instant deadline = now.plusSeconds(PICK_TIMEOUT_SECONDS);
        State state = new State(
                Phase.PICKING,
                maxNumber,
                deadline.toEpochMilli(),
                active,
                Map.of(),
                List.of(),
                List.of(),
                false,
                inactive
        );
        return GameStepResult.running(state, deadline);
    }

    @Override
    public GameStepResult<State> onAction(State state, GameContext ctx, PlayerAction action, Instant now) {
        if (state.phase() != Phase.PICKING) {
            throw new TipsyException(ErrorCode.INVALID_STAGE, "本局已亮牌结算");
        }
        if (!"PICK_NUMBER".equalsIgnoreCase(action.actionType())) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "不支持的操作: " + action.actionType());
        }
        String pid = action.playerId();
        if (!state.activePlayers().containsKey(pid)) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "你不在本局参战名单中");
        }
        if (state.picks().containsKey(pid)) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "你已经锁定数字啦，等大家一起亮牌");
        }

        int num = (int) action.getLong("number", -1L);
        if (num < 1 || num > state.maxNumber()) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "请选择 1~" + state.maxNumber() + " 之间的数字");
        }

        Map<String, Integer> nextPicks = new LinkedHashMap<>(state.picks());
        nextPicks.put(pid, num);
        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        nextInactive.remove(pid);

        State updated = new State(
                Phase.PICKING,
                state.maxNumber(),
                state.deadlineMs(),
                state.activePlayers(),
                nextPicks,
                List.of(),
                List.of(),
                false,
                nextInactive
        );
        if (hasAllRequiredPicks(updated)) {
            return settleRound(updated, false);
        }
        return GameStepResult.running(updated, Instant.ofEpochMilli(state.deadlineMs()));
    }

    @Override
    public GameStepResult<State> onTick(State state, GameContext ctx, Instant now) {
        if (state.phase() != Phase.PICKING) {
            return GameStepResult.unchanged(state);
        }
        if (now.toEpochMilli() >= state.deadlineMs()) {
            return settleRound(state, true);
        }
        return new GameStepResult<>(state, false, false, null, List.of(), null, Instant.ofEpochMilli(state.deadlineMs()));
    }

    @Override
    public GameStepResult<State> onPlayerPresenceChanged(
            State state,
            GameContext ctx,
            String playerId,
            boolean activelyOnline,
            Instant now
    ) {
        if (state.phase() != Phase.PICKING || !state.activePlayers().containsKey(playerId)) {
            return GameStepResult.unchanged(state);
        }
        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        boolean changed = activelyOnline ? nextInactive.remove(playerId) : nextInactive.add(playerId);
        if (!changed) {
            return GameStepResult.unchanged(state);
        }
        State updated = new State(
                Phase.PICKING,
                state.maxNumber(),
                state.deadlineMs(),
                state.activePlayers(),
                state.picks(),
                List.of(),
                List.of(),
                false,
                nextInactive
        );
        if (!activelyOnline && hasAllRequiredPicks(updated)) {
            return settleRound(updated, false);
        }
        return GameStepResult.running(updated, Instant.ofEpochMilli(state.deadlineMs()));
    }

    @Override
    public GameStepResult<State> onPlayerLeft(State state, GameContext ctx, String playerId, Instant now) {
        if (state.phase() != Phase.PICKING || !state.activePlayers().containsKey(playerId)) {
            return GameStepResult.unchanged(state);
        }
        Map<String, String> remaining = new LinkedHashMap<>(state.activePlayers());
        remaining.remove(playerId);
        Map<String, Integer> nextPicks = new LinkedHashMap<>(state.picks());
        nextPicks.remove(playerId);
        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        nextInactive.remove(playerId);

        if (remaining.size() < 2) {
            State ended = new State(
                    Phase.FINISHED, state.maxNumber(), state.deadlineMs(),
                    remaining, nextPicks, List.of(), List.of(), false, nextInactive
            );
            return GameStepResult.finish(ended, "人数不足 2 人，本局取消", List.of());
        }

        State updated = new State(
                Phase.PICKING, state.maxNumber(), state.deadlineMs(),
                remaining, nextPicks, List.of(), List.of(), false, nextInactive
        );
        if (hasAllRequiredPicks(updated)) {
            return settleRound(updated, false);
        }
        return GameStepResult.running(updated, Instant.ofEpochMilli(state.deadlineMs()));
    }

    @Override
    public boolean isParticipant(State state, String playerId) {
        return playerId != null && state.activePlayers().containsKey(playerId);
    }

    /**
     * 视角隔离：暗选阶段严禁泄露他人的选号，仅公布已锁定人数及自己的选择！
     */
    @Override
    public Object buildPlayerView(State state, String viewerPlayerId) {
        Integer myPick = viewerPlayerId != null ? state.picks().get(viewerPlayerId) : null;
        boolean finished = state.phase() == Phase.FINISHED;
        return new PlayerView(
                state.phase().name(),
                state.maxNumber(),
                state.deadlineMs(),
                requiredPickerCount(state),
                List.copyOf(state.picks().keySet()),
                myPick,
                finished ? state.groups() : List.of(),
                finished ? state.loserPlayerIds() : List.of(),
                finished && state.noClashRound()
        );
    }

    @Override
    public Object buildScreenView(State state) {
        boolean finished = state.phase() == Phase.FINISHED;
        return new ScreenView(
                state.phase().name(),
                state.maxNumber(),
                state.deadlineMs(),
                requiredPickerCount(state),
                List.copyOf(state.picks().keySet()),
                finished ? state.groups() : List.of(),
                finished ? state.loserPlayerIds() : List.of(),
                finished && state.noClashRound()
        );
    }

    public static int computeMaxNumber(int playerCount) {
        if (playerCount <= 4) {
            return 4;
        }
        if (playerCount <= 6) {
            return 5;
        }
        if (playerCount <= 9) {
            return 7;
        }
        return 9;
    }

    private static boolean hasAllRequiredPicks(State state) {
        return !state.picks().isEmpty()
                && state.activePlayers().keySet().stream()
                        .allMatch(pid -> state.picks().containsKey(pid) || state.inactivePlayerIds().contains(pid));
    }

    private static int requiredPickerCount(State state) {
        int count = (int) state.activePlayers().keySet().stream()
                .filter(pid -> !state.inactivePlayerIds().contains(pid) || state.picks().containsKey(pid))
                .count();
        return Math.max(1, count);
    }

    private GameStepResult<State> settleRound(State state, boolean deadlineExpired) {
        Map<Integer, List<PickedPlayer>> buckets = new LinkedHashMap<>();
        for (int n = 1; n <= state.maxNumber(); n++) {
            buckets.put(n, new ArrayList<>());
        }
        for (Map.Entry<String, Integer> e : state.picks().entrySet()) {
            String pid = e.getKey();
            int num = e.getValue();
            if (state.activePlayers().containsKey(pid) && buckets.containsKey(num)) {
                buckets.get(num).add(new PickedPlayer(pid, state.activePlayers().get(pid)));
            }
        }

        List<DrinkPenaltyEvent> penalties = new ArrayList<>();
        List<String> loserIds = new ArrayList<>();
        List<String> loserNames = new ArrayList<>();

        if (state.picks().isEmpty()) {
            for (Map.Entry<String, String> p : state.activePlayers().entrySet()) {
                loserIds.add(p.getKey());
                loserNames.add(p.getValue());
                penalties.add(DrinkPenaltyEvent.fromGame(GAME_ID, p.getKey(), null, 0.5, "全员犹豫超时，集体罚半杯"));
            }
            List<NumberGroup> emptyGroups = buckets.entrySet().stream()
                    .map(e -> new NumberGroup(e.getKey(), List.copyOf(e.getValue()), false, false))
                    .toList();
            State finished = new State(
                    Phase.FINISHED, state.maxNumber(), state.deadlineMs(),
                    state.activePlayers(), state.picks(), emptyGroups, loserIds, false, state.inactivePlayerIds()
            );
            return GameStepResult.finish(finished, "全员未选号！集体罚半杯", penalties);
        }

        boolean anyClash = false;
        for (Map.Entry<Integer, List<PickedPlayer>> entry : buckets.entrySet()) {
            int num = entry.getKey();
            List<PickedPlayer> pickers = entry.getValue();
            if (pickers.size() >= 2) {
                anyClash = true;
                for (PickedPlayer p : pickers) {
                    List<String> others = pickers.stream()
                            .filter(o -> !o.playerId().equals(p.playerId()))
                            .map(PickedPlayer::nickname)
                            .toList();
                    loserIds.add(p.playerId());
                    loserNames.add(p.nickname());
                    penalties.add(DrinkPenaltyEvent.fromGame(
                            GAME_ID,
                            p.playerId(),
                            null,
                            1.0,
                            "与 " + String.join("、", others) + " 撞号「" + num + "」"
                    ));
                }
            }
        }

        // 倒计时耗尽时，未选号的在线玩家超时受罚（暂离提前亮牌者不误罚）
        List<String> timeoutIds = new ArrayList<>();
        for (Map.Entry<String, String> p : state.activePlayers().entrySet()) {
            if (!state.picks().containsKey(p.getKey())
                    && (deadlineExpired || !state.inactivePlayerIds().contains(p.getKey()))) {
                timeoutIds.add(p.getKey());
                loserIds.add(p.getKey());
                loserNames.add(p.getValue());
                penalties.add(DrinkPenaltyEvent.fromGame(GAME_ID, p.getKey(), null, 1.0, "超时未选号"));
            }
        }

        int cowardNumber = -1;
        boolean noClashRound = !anyClash && timeoutIds.isEmpty();
        if (noClashRound) {
            for (Map.Entry<Integer, List<PickedPlayer>> entry : buckets.entrySet()) {
                if (!entry.getValue().isEmpty()) {
                    cowardNumber = entry.getKey();
                    PickedPlayer coward = entry.getValue().getFirst();
                    loserIds.add(coward.playerId());
                    loserNames.add(coward.nickname());
                    penalties.add(DrinkPenaltyEvent.fromGame(
                            GAME_ID,
                            coward.playerId(),
                            null,
                            1.0,
                            "全员零撞号 · 选「" + cowardNumber + "」最怂独饮"
                    ));
                    break;
                }
            }
        }

        final int finalCowardNum = cowardNumber;
        List<NumberGroup> groups = buckets.entrySet().stream()
                .map(e -> new NumberGroup(
                        e.getKey(),
                        List.copyOf(e.getValue()),
                        e.getValue().size() >= 2,
                        e.getKey() == finalCowardNum
                ))
                .toList();

        String summary;
        if (noClashRound && !loserNames.isEmpty()) {
            summary = "全员零撞号！选「" + cowardNumber + "」最怂的 " + loserNames.getFirst() + " 独饮";
        } else if (anyClash) {
            summary = "撞号翻车：" + String.join("、", loserNames);
        } else {
            summary = "超时受罚：" + String.join("、", loserNames);
        }

        State finished = new State(
                Phase.FINISHED,
                state.maxNumber(),
                state.deadlineMs(),
                state.activePlayers(),
                state.picks(),
                groups,
                loserIds,
                noClashRound,
                state.inactivePlayerIds()
        );
        return GameStepResult.finish(finished, summary, penalties);
    }

    public enum Phase {
        PICKING,
        FINISHED
    }

    public record PickedPlayer(String playerId, String nickname) {
    }

    public record NumberGroup(
            int number,
            List<PickedPlayer> players,
            boolean clashed,
            boolean coward
    ) {
        public NumberGroup {
            players = List.copyOf(players);
        }
    }

    public record State(
            Phase phase,
            int maxNumber,
            long deadlineMs,
            Map<String, String> activePlayers,
            Map<String, Integer> picks,
            List<NumberGroup> groups,
            List<String> loserPlayerIds,
            boolean noClashRound,
            Set<String> inactivePlayerIds
    ) {
        public State {
            activePlayers = Map.copyOf(activePlayers);
            picks = Map.copyOf(picks);
            groups = List.copyOf(groups);
            loserPlayerIds = List.copyOf(loserPlayerIds);
            inactivePlayerIds = inactivePlayerIds == null ? Set.of() : Set.copyOf(inactivePlayerIds);
        }
    }

    public record PlayerView(
            String phase,
            int maxNumber,
            long deadlineMs,
            int requiredPickers,
            List<String> pickedPlayerIds,
            Integer myPickedNumber,
            List<NumberGroup> groups,
            List<String> loserPlayerIds,
            boolean noClashRound
    ) {
    }

    public record ScreenView(
            String phase,
            int maxNumber,
            long deadlineMs,
            int requiredPickers,
            List<String> pickedPlayerIds,
            List<NumberGroup> groups,
            List<String> loserPlayerIds,
            boolean noClashRound
    ) {
    }
}
