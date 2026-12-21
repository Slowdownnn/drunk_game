package com.tipsy.engine.plugin.game.silentactor;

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
        id = SilentActorGame.GAME_ID,
        name = "无声影帝",
        shortRule = "1人秘密拿无声小动作！全桌先抬头互盯找破绽，再投票抓影帝：抓中影帝喝1.5杯，没抓到投错者各喝0.5杯！",
        minPlayers = 3,
        maxPlayers = 12,
        pace = PaceTag.SOCIAL_ROAST,
        intensity = IntensityLevel.NORMAL
)
public class SilentActorGame implements MiniGame<SilentActorGame.State> {

    public static final String GAME_ID = "silent_actor";
    public static final long OBSERVE_SECONDS = 25L;
    public static final long VOTE_SECONDS = 20L;

    private static final List<String> BUILT_IN_ACTIONS = List.of(
            "自然地摸一下自己的耳朵或耳垂",
            "端起酒杯凑到嘴边假装要喝又放回桌面",
            "盯住你对面的人保持微笑 2 秒钟",
            "假装不经意地整理一下头发或衣领",
            "用一根手指轻轻敲击桌面两下",
            "偷偷对左手边的人眨一下眼睛",
            "双手交叉抱胸，再自然松开",
            "故意长叹一口气并稍微皱一下眉",
            "低头看一眼手机再立刻抬头环视全场",
            "用手背轻轻碰一下自己的下巴或鼻子",
            "假装伸个小懒腰或活动一下脖子",
            "把桌上的杯子或纸巾悄悄挪动一点位置",
            "咬住下嘴唇憋笑 2 秒钟",
            "朝右手边的人轻轻点一下头",
            "假装突然想起什么似的微微挑一下眉",
            "用双手轻轻捧住自己的杯子 2 秒",
            "把视线从最左边慢慢扫视到最右边",
            "假装清一下嗓子并抬手挡一下嘴",
            "轻轻拍一下自己的大腿或膝盖",
            "对着空气偷偷比一个极小的 OK 手势"
    );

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
        return startFreshObserve(ctx, active, inactive, now, null);
    }

    @Override
    public GameStepResult<State> onAction(State state, GameContext ctx, PlayerAction action, Instant now) {
        if (state.phase() == Phase.FINISHED) {
            throw new TipsyException(ErrorCode.INVALID_STAGE, "本局已揭晓结算");
        }
        if (state.phase() != Phase.VOTING) {
            throw new TipsyException(ErrorCode.INVALID_STAGE, "还在抬头观察期，先盯紧全场别急着投票");
        }
        if (!"CAST_VOTE".equalsIgnoreCase(action.actionType())) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "不支持的操作: " + action.actionType());
        }
        String voterId = action.playerId();
        if (!state.activePlayers().containsKey(voterId)) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "你不在本局名单中");
        }
        if (state.votes().containsKey(voterId)) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "你已经指认完毕，等待揭晓");
        }
        String targetId = action.getString("targetPlayerId");
        if (targetId == null || !state.activePlayers().containsKey(targetId)) {
            throw new TipsyException(ErrorCode.INVALID_TARGET, "请选择一位在座玩家");
        }
        if (targetId.equals(voterId)) {
            throw new TipsyException(ErrorCode.INVALID_TARGET, "不能指认自己");
        }

        Map<String, String> nextVotes = new LinkedHashMap<>(state.votes());
        nextVotes.put(voterId, targetId);
        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        nextInactive.remove(voterId);

        State updated = new State(
                Phase.VOTING,
                state.actorPlayerId(),
                state.actorAction(),
                state.phaseDeadlineMs(),
                state.activePlayers(),
                nextVotes,
                List.of(),
                List.of(),
                false,
                nextInactive
        );
        if (hasAllRequiredVotes(updated)) {
            return settleRound(updated);
        }
        return GameStepResult.running(updated, Instant.ofEpochMilli(state.phaseDeadlineMs()));
    }

    @Override
    public GameStepResult<State> onTick(State state, GameContext ctx, Instant now) {
        if (state.phase() == Phase.FINISHED) {
            return GameStepResult.unchanged(state);
        }
        long nowMs = now.toEpochMilli();
        if (nowMs >= state.phaseDeadlineMs()) {
            if (state.phase() == Phase.OBSERVING) {
                Instant voteDeadline = now.plusSeconds(VOTE_SECONDS);
                State voting = new State(
                        Phase.VOTING,
                        state.actorPlayerId(),
                        state.actorAction(),
                        voteDeadline.toEpochMilli(),
                        state.activePlayers(),
                        Map.of(),
                        List.of(),
                        List.of(),
                        false,
                        state.inactivePlayerIds()
                );
                return GameStepResult.runningWithToast(
                        voting,
                        "观察结束！低头一键揪出刚才的【无声影帝】",
                        voteDeadline
                );
            }
            return settleRound(state);
        }
        return new GameStepResult<>(state, false, false, null, List.of(), null, Instant.ofEpochMilli(state.phaseDeadlineMs()));
    }

    @Override
    public GameStepResult<State> onPlayerPresenceChanged(
            State state,
            GameContext ctx,
            String playerId,
            boolean activelyOnline,
            Instant now
    ) {
        if (state.phase() == Phase.FINISHED || !state.activePlayers().containsKey(playerId)) {
            return GameStepResult.unchanged(state);
        }
        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        boolean changed = activelyOnline ? nextInactive.remove(playerId) : nextInactive.add(playerId);
        if (!changed) {
            return GameStepResult.unchanged(state);
        }
        State updated = new State(
                state.phase(),
                state.actorPlayerId(),
                state.actorAction(),
                state.phaseDeadlineMs(),
                state.activePlayers(),
                state.votes(),
                List.of(),
                List.of(),
                false,
                nextInactive
        );
        if (state.phase() == Phase.VOTING && !activelyOnline && hasAllRequiredVotes(updated)) {
            return settleRound(updated);
        }
        return GameStepResult.running(updated, Instant.ofEpochMilli(state.phaseDeadlineMs()));
    }

    @Override
    public GameStepResult<State> onPlayerLeft(State state, GameContext ctx, String playerId, Instant now) {
        if (state.phase() == Phase.FINISHED || !state.activePlayers().containsKey(playerId)) {
            return GameStepResult.unchanged(state);
        }
        Map<String, String> remaining = new LinkedHashMap<>(state.activePlayers());
        remaining.remove(playerId);
        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        nextInactive.remove(playerId);

        if (playerId.equals(state.actorPlayerId())) {
            State cancelled = new State(
                    Phase.FINISHED, state.actorPlayerId(), state.actorAction(),
                    state.phaseDeadlineMs(), remaining, Map.of(), List.of(), List.of(), false, nextInactive
            );
            return GameStepResult.finish(cancelled, "本局影帝中途离场，本局取消", List.of());
        }

        if (remaining.size() < 2) {
            State cancelled = new State(
                    Phase.FINISHED, state.actorPlayerId(), state.actorAction(),
                    state.phaseDeadlineMs(), remaining, Map.of(), List.of(), List.of(), false, nextInactive
            );
            return GameStepResult.finish(cancelled, "在座人数不足，本局取消", List.of());
        }

        Map<String, String> cleanedVotes = new LinkedHashMap<>();
        state.votes().forEach((voter, target) -> {
            if (!voter.equals(playerId) && remaining.containsKey(target)) {
                cleanedVotes.put(voter, target);
            }
        });
        State updated = new State(
                state.phase(),
                state.actorPlayerId(),
                state.actorAction(),
                state.phaseDeadlineMs(),
                remaining,
                cleanedVotes,
                List.of(),
                List.of(),
                false,
                nextInactive
        );
        if (state.phase() == Phase.VOTING && hasAllRequiredVotes(updated)) {
            return settleRound(updated);
        }
        return GameStepResult.running(updated, Instant.ofEpochMilli(state.phaseDeadlineMs()));
    }

    @Override
    public boolean supportsRerollPrompt() {
        return true;
    }

    @Override
    public boolean supportsAdvancePhase(State state) {
        return state != null && state.phase() == Phase.OBSERVING;
    }

    @Override
    public boolean isParticipant(State state, String playerId) {
        return playerId != null && state.activePlayers().containsKey(playerId);
    }

    @Override
    public GameStepResult<State> onHostRerollPrompt(State state, GameContext ctx, Instant now) {
        if (state.phase() == Phase.FINISHED || state.activePlayers().size() < 2) {
            return GameStepResult.unchanged(state);
        }
        return startFreshObserve(ctx, state.activePlayers(), state.inactivePlayerIds(), now, "房主重新派发了影帝与新动作，请长按查看底牌！");
    }

    @Override
    public GameStepResult<State> onHostAdvancePhase(State state, GameContext ctx, Instant now) {
        if (state.phase() != Phase.OBSERVING) {
            return GameStepResult.unchanged(state);
        }
        Instant voteDeadline = now.plusSeconds(VOTE_SECONDS);
        State voting = new State(
                Phase.VOTING,
                state.actorPlayerId(),
                state.actorAction(),
                voteDeadline.toEpochMilli(),
                state.activePlayers(),
                Map.of(),
                List.of(),
                List.of(),
                false,
                state.inactivePlayerIds()
        );
        return GameStepResult.runningWithToast(
                voting,
                "房主已开启指认！低头一键揪出【无声影帝】",
                voteDeadline
        );
    }

    /**
     * 视角隔离：
     * - 观察期与投票期，只有影帝本人能看到 isActor=true 和 secretAction，其他玩家与围观者绝不可见；
     * - 投票期严禁泄露他人投给了谁；仅在 FINISHED 揭晓影帝身份、任务动作与得票汇总！
     */
    @Override
    public Object buildPlayerView(State state, String viewerPlayerId) {
        boolean finished = state.phase() == Phase.FINISHED;
        boolean viewerIsActor = viewerPlayerId != null && viewerPlayerId.equals(state.actorPlayerId());
        List<CandidateDto> candidates = state.activePlayers().entrySet().stream()
                .map(e -> new CandidateDto(e.getKey(), e.getValue()))
                .toList();
        return new PlayerView(
                state.phase().name(),
                state.phaseDeadlineMs(),
                viewerIsActor,
                viewerIsActor ? state.actorAction() : null,
                candidates,
                requiredVoterCount(state),
                List.copyOf(state.votes().keySet()),
                viewerPlayerId != null ? state.votes().get(viewerPlayerId) : null,
                finished ? state.actorPlayerId() : null,
                finished ? state.activePlayers().getOrDefault(state.actorPlayerId(), "离场影帝") : null,
                finished ? state.actorAction() : null,
                finished && state.actorCaught(),
                finished ? state.tallies() : List.of(),
                finished ? state.loserPlayerIds() : List.of()
        );
    }

    @Override
    public Object buildScreenView(State state) {
        boolean finished = state.phase() == Phase.FINISHED;
        return new ScreenView(
                state.phase().name(),
                state.phaseDeadlineMs(),
                requiredVoterCount(state),
                List.copyOf(state.votes().keySet()),
                finished ? state.actorPlayerId() : null,
                finished ? state.activePlayers().getOrDefault(state.actorPlayerId(), "离场影帝") : null,
                finished ? state.actorAction() : null,
                finished && state.actorCaught(),
                finished ? state.tallies() : List.of(),
                finished ? state.loserPlayerIds() : List.of()
        );
    }

    private GameStepResult<State> startFreshObserve(
            GameContext ctx,
            Map<String, String> active,
            Set<String> inactive,
            Instant now,
            String toast
    ) {
        List<String> ids = new ArrayList<>(active.keySet());
        List<String> onlineIds = ids.stream().filter(id -> !inactive.contains(id)).toList();
        List<String> pool = onlineIds.isEmpty() ? ids : onlineIds;
        String actorId = pool.get(ctx.random().nextInt(pool.size()));

        var picked = ctx.drawPrompt("SILENT_ACTOR", BUILT_IN_ACTIONS);
        String actionText = picked.customSubmitted() ? "【匿名投稿】" + picked.text() : picked.text();
        Instant observeDeadline = now.plusSeconds(OBSERVE_SECONDS);

        State state = new State(
                Phase.OBSERVING,
                actorId,
                actionText,
                observeDeadline.toEpochMilli(),
                active,
                Map.of(),
                List.of(),
                List.of(),
                false,
                inactive
        );
        if (toast != null) {
            return GameStepResult.runningWithToast(state, toast, observeDeadline);
        }
        return GameStepResult.running(state, observeDeadline);
    }

    private static boolean hasAllRequiredVotes(State state) {
        return !state.votes().isEmpty()
                && state.activePlayers().keySet().stream()
                        .allMatch(pid -> state.votes().containsKey(pid) || state.inactivePlayerIds().contains(pid));
    }

    private static int requiredVoterCount(State state) {
        int count = (int) state.activePlayers().keySet().stream()
                .filter(pid -> !state.inactivePlayerIds().contains(pid) || state.votes().containsKey(pid))
                .count();
        return Math.max(1, count);
    }

    private GameStepResult<State> settleRound(State state) {
        Map<String, Integer> countMap = new LinkedHashMap<>();
        state.activePlayers().keySet().forEach(pid -> countMap.put(pid, 0));
        for (String target : state.votes().values()) {
            countMap.computeIfPresent(target, (k, v) -> v + 1);
        }

        List<TallyRow> tallies = countMap.entrySet().stream()
                .map(e -> new TallyRow(
                        e.getKey(),
                        state.activePlayers().get(e.getKey()),
                        e.getValue(),
                        e.getKey().equals(state.actorPlayerId())
                ))
                .sorted(Comparator.comparingInt(TallyRow::votes).reversed())
                .toList();

        int maxVotes = tallies.isEmpty() ? 0 : tallies.getFirst().votes();
        int actorVotes = countMap.getOrDefault(state.actorPlayerId(), 0);
        // 侦探 >= 3 人时要求至少 2 票抓包，避免多数人超时没投、仅靠 1 票蒙中就让影帝独喝 1.5 杯
        int detectiveCount = Math.max(1, state.activePlayers().size() - 1);
        int minCatchVotes = detectiveCount >= 3 ? 2 : 1;
        boolean actorCaught = actorVotes >= minCatchVotes && actorVotes == maxVotes;

        String actorNick = state.activePlayers().getOrDefault(state.actorPlayerId(), "影帝");
        List<DrinkPenaltyEvent> penalties = new ArrayList<>();
        List<String> loserIds = new ArrayList<>();

        if (actorCaught) {
            loserIds.add(state.actorPlayerId());
            String leadDetective = state.votes().entrySet().stream()
                    .filter(e -> state.actorPlayerId().equals(e.getValue()))
                    .map(Map.Entry::getKey)
                    .findFirst().orElse(null);
            penalties.add(DrinkPenaltyEvent.fromGame(
                    GAME_ID,
                    state.actorPlayerId(),
                    leadDetective,
                    1.5,
                    "影帝演技暴露被抓包（得 " + actorVotes + " 票）"
            ));
        } else {
            for (Map.Entry<String, String> p : state.activePlayers().entrySet()) {
                String pid = p.getKey();
                if (pid.equals(state.actorPlayerId())) {
                    continue;
                }
                String voted = state.votes().get(pid);
                if (state.actorPlayerId().equals(voted)) {
                    continue;
                }
                if (voted == null && state.inactivePlayerIds().contains(pid)) {
                    continue;
                }
                loserIds.add(pid);
                String reason = voted == null
                        ? "未指认出影帝「" + actorNick + "」"
                        : "错放影帝「" + actorNick + "」";
                penalties.add(DrinkPenaltyEvent.fromGame(
                        GAME_ID,
                        pid,
                        state.actorPlayerId(),
                        0.5,
                        reason
                ));
            }
        }

        String summary = actorCaught
                ? "破案成功！影帝 " + actorNick + " 演技穿帮喝 1.5 杯"
                : "影帝 " + actorNick + " 完美骗过全场！看走眼的人各喝 0.5 杯";

        State finished = new State(
                Phase.FINISHED,
                state.actorPlayerId(),
                state.actorAction(),
                state.phaseDeadlineMs(),
                state.activePlayers(),
                state.votes(),
                tallies,
                loserIds,
                actorCaught,
                state.inactivePlayerIds()
        );
        return GameStepResult.finish(finished, summary, penalties);
    }

    public enum Phase {
        OBSERVING,
        VOTING,
        FINISHED
    }

    public record CandidateDto(String playerId, String nickname) {
    }

    public record TallyRow(String playerId, String nickname, int votes, boolean actor) {
    }

    public record State(
            Phase phase,
            String actorPlayerId,
            String actorAction,
            long phaseDeadlineMs,
            Map<String, String> activePlayers,
            Map<String, String> votes,
            List<TallyRow> tallies,
            List<String> loserPlayerIds,
            boolean actorCaught,
            Set<String> inactivePlayerIds
    ) {
        public State {
            activePlayers = Map.copyOf(activePlayers);
            votes = Map.copyOf(votes);
            tallies = List.copyOf(tallies);
            loserPlayerIds = List.copyOf(loserPlayerIds);
            inactivePlayerIds = inactivePlayerIds == null ? Set.of() : Set.copyOf(inactivePlayerIds);
        }
    }

    public record PlayerView(
            String phase,
            long phaseDeadlineMs,
            boolean isActor,
            String secretAction,
            List<CandidateDto> candidates,
            int requiredVoters,
            List<String> votedPlayerIds,
            String myVotedTargetId,
            String revealedActorId,
            String revealedActorNickname,
            String revealedAction,
            boolean actorCaught,
            List<TallyRow> tallies,
            List<String> loserPlayerIds
    ) {
    }

    public record ScreenView(
            String phase,
            long phaseDeadlineMs,
            int requiredVoters,
            List<String> votedPlayerIds,
            String revealedActorId,
            String revealedActorNickname,
            String revealedAction,
            boolean actorCaught,
            List<TallyRow> tallies,
            List<String> loserPlayerIds
    ) {
    }
}
