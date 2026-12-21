package com.tipsy.engine.plugin.game.shadyvote;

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
        id = ShadyVoteGame.GAME_ID,
        name = "缺德盲投",
        shortRule = "匿名投票指认在座损友！注意看本局是【票王受罚】还是【少数派受罚】，倒计时结束统一亮票！",
        minPlayers = 3,
        maxPlayers = 12,
        pace = PaceTag.SOCIAL_ROAST,
        intensity = IntensityLevel.WILD
)
public class ShadyVoteGame implements MiniGame<ShadyVoteGame.State> {

    public static final String GAME_ID = "shady_vote";
    public static final long VOTE_TIMEOUT_SECONDS = 25L;

    private static final List<String> QUESTIONS = List.of(
            "在座谁最容易喝断片还嘴硬说“我没醉”？",
            "如果全桌一起流落荒岛，谁会第一个把队友卖了换吃的？",
            "在座谁表面看起来最老实，实际上最会撩？",
            "谁喝多了最可能给前任或暗恋对象发消息，第二天醒来疯狂后悔？",
            "今晚散场的时候，谁最有可能找借口偷偷先溜？",
            "如果有人中了五千万彩票，在座谁最可能一声不吭假装没中？",
            "在座谁的酒桌吹牛水分含量最高？",
            "谁最容易因为一点小事在心里记仇三年？",
            "在座谁的手机相册或浏览记录最不敢投屏到电视上？",
            "如果大家一起合伙开店，谁最可能把店吃垮？",
            "谁是今晚整张桌子上最会装无辜的“老狐狸”？",
            "在座谁谈恋爱前后的反差最大？",
            "如果明天世界末日，今晚谁会干出最离谱的事？",
            "在座谁最经常嘴上喊着减肥早睡，结果凌晨两点还在刷手机点外卖？",
            "谁看起来最潇洒，其实是个顶级恋爱脑？",
            "如果穿越回古代宫斗剧，在座谁活不过第一集？",
            "反过来，如果进宫斗剧，在座谁最能苟到大结局当太后/摄政王？",
            "在座谁最容易被路边算命或理财骗局忽悠？",
            "谁的微信置顶或小号里藏的秘密最多？",
            "如果全桌人一起去密室逃脱，谁叫得最大声跑得最快？",
            "在座谁最爱嘴上说“下次一定请客”，但永远在下次？",
            "谁最有可能闪婚让所有人惊掉下巴？",
            "在座谁喝醉后的行为最像幼儿园小朋友？",
            "如果被外星人抓去做人类样本，派谁去最丢地球人的脸？",
            "在座谁最擅长已读不回或意念回复？",
            "谁最容易对刚认识三天的人产生人生错觉？",
            "在座谁发朋友圈精修一小时，配文假装随手一拍？",
            "谁是这桌人里最靠谱、半夜出事打给TA肯定会接的人？（投给最铁的人喝一杯敬酒！）",
            "在座谁最能花钱买一堆毫无卵用的奇怪东西？",
            "如果全桌人组团出道，谁最适合当全团的搞笑担当？",
            "在座谁最嘴硬心软，刀子嘴豆腐心？",
            "谁每次出门聚会嘴上说“已经在路上了”，其实刚穿鞋？"
    );

    @Override
    public GameStepResult<State> onStart(GameContext ctx, List<PlayerRef> players, Instant now) {
        Map<String, String> candidates = new LinkedHashMap<>();
        Set<String> inactive = new LinkedHashSet<>();
        for (PlayerRef p : players) {
            candidates.put(p.playerId(), p.nickname());
            if (!p.activelyOnline()) {
                inactive.add(p.playerId());
            }
        }
        var prompt = ctx.drawPrompt("SHADY_VOTE", QUESTIONS);
        String question = prompt.customSubmitted() ? "【匿名投稿】" + prompt.text() : prompt.text();
        String requestedMode = ctx.optionString("mode", "AUTO").toUpperCase();
        VoteMode mode = switch (requestedMode) {
            case "MAJORITY" -> VoteMode.MAJORITY;
            case "MINORITY" -> VoteMode.MINORITY;
            default -> ctx.random().nextInt(100) < 70 ? VoteMode.MAJORITY : VoteMode.MINORITY;
        };

        Instant deadline = now.plusSeconds(VOTE_TIMEOUT_SECONDS);
        State state = new State(
                Phase.VOTING,
                question,
                mode,
                deadline.toEpochMilli(),
                candidates,
                Map.of(),
                List.of(),
                List.of(),
                inactive
        );
        return GameStepResult.running(state, deadline);
    }

    @Override
    public GameStepResult<State> onAction(State state, GameContext ctx, PlayerAction action, Instant now) {
        if (state.phase() != Phase.VOTING) {
            throw new TipsyException(ErrorCode.INVALID_STAGE, "本局投票已截止");
        }
        if (!"CAST_VOTE".equalsIgnoreCase(action.actionType())) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "不支持的动作: " + action.actionType());
        }
        String voterId = action.playerId();
        if (!state.activePlayers().containsKey(voterId)) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "你不在本局投票名单中");
        }
        if (state.ballots().containsKey(voterId)) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "你已经投过票啦，匿名落子无悔！");
        }

        String targetId = action.getString("targetPlayerId");
        if (targetId == null || !state.activePlayers().containsKey(targetId)) {
            throw new TipsyException(ErrorCode.INVALID_TARGET, "请选择有效的在座玩家");
        }

        Map<String, String> nextBallots = new LinkedHashMap<>(state.ballots());
        nextBallots.put(voterId, targetId);
        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        nextInactive.remove(voterId);

        State updated = new State(
                Phase.VOTING,
                state.question(),
                state.mode(),
                state.deadlineMs(),
                state.activePlayers(),
                nextBallots,
                List.of(),
                List.of(),
                nextInactive
        );

        if (hasAllRequiredVotes(updated)) {
            return settleVotes(updated, false);
        }
        return GameStepResult.running(updated, Instant.ofEpochMilli(state.deadlineMs()));
    }

    @Override
    public GameStepResult<State> onTick(State state, GameContext ctx, Instant now) {
        if (state.phase() != Phase.VOTING) {
            return GameStepResult.unchanged(state);
        }
        if (now.toEpochMilli() >= state.deadlineMs()) {
            return settleVotes(state, true);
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
        if (state.phase() != Phase.VOTING || !state.activePlayers().containsKey(playerId)) {
            return GameStepResult.unchanged(state);
        }
        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        boolean changed = activelyOnline ? nextInactive.remove(playerId) : nextInactive.add(playerId);
        if (!changed) {
            return GameStepResult.unchanged(state);
        }
        State updated = new State(
                Phase.VOTING,
                state.question(),
                state.mode(),
                state.deadlineMs(),
                state.activePlayers(),
                state.ballots(),
                List.of(),
                List.of(),
                nextInactive
        );
        // 投票类游戏：AWAY 暂离玩家不计入阻塞应投人数，前台在场玩家全部投完即刻开票
        if (!activelyOnline && hasAllRequiredVotes(updated)) {
            return settleVotes(updated, false);
        }
        return GameStepResult.running(updated, Instant.ofEpochMilli(state.deadlineMs()));
    }

    @Override
    public GameStepResult<State> onPlayerLeft(State state, GameContext ctx, String playerId, Instant now) {
        if (state.phase() != Phase.VOTING || !state.activePlayers().containsKey(playerId)) {
            return GameStepResult.unchanged(state);
        }
        Map<String, String> remaining = new LinkedHashMap<>(state.activePlayers());
        remaining.remove(playerId);
        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        nextInactive.remove(playerId);

        Map<String, String> cleanedBallots = new LinkedHashMap<>();
        state.ballots().forEach((voter, target) -> {
            if (!voter.equals(playerId) && remaining.containsKey(target)) {
                cleanedBallots.put(voter, target);
            }
        });

        if (remaining.size() < 2) {
            State ended = new State(Phase.FINISHED, state.question(), state.mode(), state.deadlineMs(), remaining, cleanedBallots, List.of(), List.of(), nextInactive);
            return GameStepResult.finish(ended, "人数不足，本局盲投取消", List.of());
        }

        State updated = new State(
                Phase.VOTING,
                state.question(),
                state.mode(),
                state.deadlineMs(),
                remaining,
                cleanedBallots,
                List.of(),
                List.of(),
                nextInactive
        );
        if (cleanedBallots.size() >= remaining.size() || hasAllRequiredVotes(updated)) {
            return settleVotes(updated, false);
        }
        return GameStepResult.running(updated, Instant.ofEpochMilli(state.deadlineMs()));
    }

    @Override
    public boolean supportsRerollPrompt() {
        return true;
    }

    @Override
    public boolean isParticipant(State state, String playerId) {
        return playerId != null && state.activePlayers().containsKey(playerId);
    }

    @Override
    public GameStepResult<State> onHostRerollPrompt(State state, GameContext ctx, Instant now) {
        if (state.phase() != Phase.VOTING) {
            return GameStepResult.unchanged(state);
        }
        var prompt = ctx.drawPrompt("SHADY_VOTE", QUESTIONS);
        String newQuestion = prompt.customSubmitted() ? "【匿名投稿】" + prompt.text() : prompt.text();
        Instant nextDeadline = now.plusSeconds(VOTE_TIMEOUT_SECONDS);
        State rerolled = new State(
                Phase.VOTING,
                newQuestion,
                state.mode(),
                nextDeadline.toEpochMilli(),
                state.activePlayers(),
                Map.of(),
                List.of(),
                List.of(),
                state.inactivePlayerIds()
        );
        return GameStepResult.runningWithToast(
                rerolled,
                "房主换了一道新题，请重新匿名投票",
                nextDeadline
        );
    }

    /**
     * 视角隔离：投票期间绝不泄露任何人的投票目标；开票后也只公布每位候选人的总得票数，严格保护匿名性！
     */
    @Override
    public Object buildPlayerView(State state, String viewerPlayerId) {
        String myTarget = state.ballots().get(viewerPlayerId);
        List<CandidateDto> candidates = state.activePlayers().entrySet().stream()
                .map(e -> new CandidateDto(e.getKey(), e.getValue()))
                .toList();
        return new PlayerView(
                state.phase().name(),
                state.question(),
                state.mode().name(),
                state.mode().title(),
                state.deadlineMs(),
                candidates,
                List.copyOf(state.ballots().keySet()),
                myTarget,
                state.phase() == Phase.FINISHED ? state.tallies() : List.of(),
                state.phase() == Phase.FINISHED ? state.loserPlayerIds() : List.of(),
                requiredVoterCount(state)
        );
    }

    @Override
    public Object buildScreenView(State state) {
        return new ScreenView(
                state.phase().name(),
                state.question(),
                state.mode().name(),
                state.mode().title(),
                state.deadlineMs(),
                requiredVoterCount(state),
                List.copyOf(state.ballots().keySet()),
                state.phase() == Phase.FINISHED ? state.tallies() : List.of(),
                state.phase() == Phase.FINISHED ? state.loserPlayerIds() : List.of()
        );
    }

    private static boolean hasAllRequiredVotes(State state) {
        return !state.ballots().isEmpty()
                && state.activePlayers().keySet().stream()
                        .allMatch(pid -> state.ballots().containsKey(pid) || state.inactivePlayerIds().contains(pid));
    }

    private static int requiredVoterCount(State state) {
        int count = (int) state.activePlayers().keySet().stream()
                .filter(pid -> !state.inactivePlayerIds().contains(pid) || state.ballots().containsKey(pid))
                .count();
        return Math.max(1, count);
    }

    private GameStepResult<State> settleVotes(State state, boolean deadlineExpired) {
        Map<String, Integer> countMap = new LinkedHashMap<>();
        state.activePlayers().keySet().forEach(pid -> countMap.put(pid, 0));
        for (String target : state.ballots().values()) {
            countMap.computeIfPresent(target, (k, v) -> v + 1);
        }

        List<TallyRow> tallies = countMap.entrySet().stream()
                .map(e -> new TallyRow(e.getKey(), state.activePlayers().get(e.getKey()), e.getValue()))
                .sorted(Comparator.comparingInt(TallyRow::votes).reversed())
                .toList();

        List<DrinkPenaltyEvent> penalties = new ArrayList<>();
        List<String> loserIds = new ArrayList<>();
        List<String> loserNames = new ArrayList<>();

        if (state.ballots().isEmpty()) {
            for (Map.Entry<String, String> p : state.activePlayers().entrySet()) {
                loserIds.add(p.getKey());
                loserNames.add(p.getValue());
                penalties.add(DrinkPenaltyEvent.fromGame(GAME_ID, p.getKey(), null, 0.5, "全员装死未投票，集体自罚半杯"));
            }
            State finished = new State(Phase.FINISHED, state.question(), state.mode(), state.deadlineMs(), state.activePlayers(), state.ballots(), tallies, loserIds, state.inactivePlayerIds());
            return GameStepResult.finish(finished, "全员弃权！集体罚半杯！", penalties);
        }

        if (state.mode() == VoteMode.MAJORITY) {
            int maxVotes = tallies.getFirst().votes();
            for (TallyRow row : tallies) {
                if (row.votes() == maxVotes && maxVotes > 0) {
                    loserIds.add(row.playerId());
                    loserNames.add(row.nickname());
                    penalties.add(DrinkPenaltyEvent.fromGame(
                            GAME_ID,
                            row.playerId(),
                            null,
                            1.0,
                            String.format("最高票 · %d 票", row.votes())
                    ));
                }
            }
            String summary = "最高票：" + String.join("、", loserNames);
            State finished = new State(Phase.FINISHED, state.question(), state.mode(), state.deadlineMs(), state.activePlayers(), state.ballots(), tallies, loserIds, state.inactivePlayerIds());
            return GameStepResult.finish(finished, summary, penalties);
        } else {
            // MINORITY 模式：投给了“有人得票但票数最少选项”的投票者 + 倒计时耗尽仍未投票的在场逃兵受罚（暂离提前开票者不误判弃权）
            int minNonZeroVotes = tallies.stream()
                    .mapToInt(TallyRow::votes)
                    .filter(v -> v > 0)
                    .min()
                    .orElse(0);
            int maxVotes = tallies.getFirst().votes();

            // 如果所有得票候选人票数完全一样（例如全员互投1票），则投出了冷门共识失败，全员或未投票者处理
            for (Map.Entry<String, String> p : state.activePlayers().entrySet()) {
                String pid = p.getKey();
                String nick = p.getValue();
                String votedTarget = state.ballots().get(pid);
                if (votedTarget == null) {
                    if (deadlineExpired || !state.inactivePlayerIds().contains(pid)) {
                        loserIds.add(pid);
                        loserNames.add(nick);
                        penalties.add(DrinkPenaltyEvent.fromGame(GAME_ID, pid, null, 1.0, "投票超时弃权"));
                    }
                } else if (minNonZeroVotes < maxVotes && countMap.getOrDefault(votedTarget, 0) == minNonZeroVotes) {
                    loserIds.add(pid);
                    loserNames.add(nick);
                    penalties.add(DrinkPenaltyEvent.fromGame(
                            GAME_ID,
                            pid,
                            null,
                            1.0,
                            "少数派 · 所投仅 " + minNonZeroVotes + " 票"
                    ));
                }
            }

            String summary;
            if (penalties.isEmpty()) {
                // 所有人票型完全平分，退化为得票者共饮半杯助兴
                for (TallyRow row : tallies) {
                    if (row.votes() > 0) {
                        loserIds.add(row.playerId());
                        loserNames.add(row.nickname());
                        penalties.add(DrinkPenaltyEvent.fromGame(GAME_ID, row.playerId(), null, 0.5, "盲投达成诡异平票，得票者共饮半杯"));
                    }
                }
                summary = "平票结算：" + String.join("、", loserNames);
            } else {
                summary = "少数派：" + String.join("、", loserNames);
            }
            State finished = new State(Phase.FINISHED, state.question(), state.mode(), state.deadlineMs(), state.activePlayers(), state.ballots(), tallies, loserIds, state.inactivePlayerIds());
            return GameStepResult.finish(finished, summary, penalties);
        }
    }

    public enum Phase {
        VOTING,
        FINISHED
    }

    public enum VoteMode {
        MAJORITY("票王受罚（得票最多的人喝）"),
        MINORITY("少数派受罚（投了最冷门选项的人喝）");

        private final String title;

        VoteMode(String title) {
            this.title = title;
        }

        public String title() {
            return title;
        }
    }

    public record CandidateDto(String playerId, String nickname) {
    }

    public record TallyRow(String playerId, String nickname, int votes) {
    }

    public record State(
            Phase phase,
            String question,
            VoteMode mode,
            long deadlineMs,
            Map<String, String> activePlayers,
            Map<String, String> ballots,
            List<TallyRow> tallies,
            List<String> loserPlayerIds,
            Set<String> inactivePlayerIds
    ) {
        public State(
                Phase phase,
                String question,
                VoteMode mode,
                long deadlineMs,
                Map<String, String> activePlayers,
                Map<String, String> ballots,
                List<TallyRow> tallies,
                List<String> loserPlayerIds
        ) {
            this(phase, question, mode, deadlineMs, activePlayers, ballots, tallies, loserPlayerIds, Set.of());
        }

        public State {
            activePlayers = Map.copyOf(activePlayers);
            ballots = Map.copyOf(ballots);
            tallies = List.copyOf(tallies);
            loserPlayerIds = List.copyOf(loserPlayerIds);
            inactivePlayerIds = inactivePlayerIds == null ? Set.of() : Set.copyOf(inactivePlayerIds);
        }
    }

    public record PlayerView(
            String phase,
            String question,
            String mode,
            String modeTitle,
            long deadlineMs,
            List<CandidateDto> candidates,
            List<String> votedPlayerIds,
            String myVotedTargetId,
            List<TallyRow> tallies,
            List<String> loserPlayerIds,
            int requiredVoters
    ) {
    }

    public record ScreenView(
            String phase,
            String question,
            String mode,
            String modeTitle,
            long deadlineMs,
            int totalPlayers,
            List<String> votedPlayerIds,
            List<TallyRow> tallies,
            List<String> loserPlayerIds
    ) {
    }
}
