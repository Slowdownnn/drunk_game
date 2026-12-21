package com.tipsy.engine.plugin.game.teamsync;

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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

@Component
@GameMeta(
        id = TeamSyncGame.GAME_ID,
        name = "红蓝分队默契考验",
        shortRule = "系统随机分红蓝两队做默契二选一！同队全员答案一致才算过关，出现叛徒更分裂的一队全员干杯。",
        minPlayers = 4,
        maxPlayers = 12,
        pace = PaceTag.TEAM_BATTLE,
        intensity = IntensityLevel.NORMAL
)
public class TeamSyncGame implements MiniGame<TeamSyncGame.State> {

    public static final String GAME_ID = "team_sync";
    public static final long CHOOSE_TIMEOUT_SECONDS = 20L;

    private static final List<String> DILEMMAS = List.of(
            "吃火锅蘸料：麻酱派 / 油碟派",
            "突然中了一千万：当场裸辞 / 装作没事继续上班",
            "喝酒风格：小口慢抿 / 痛快一口闷",
            "周末理想状态：出门聚会浪到半夜 / 宅家躺平点外卖",
            "宿醉醒来第一口：冰镇快乐水 / 热汤热粥",
            "回微信习惯：看到就秒回 / 攒着意念回复",
            "豆腐脑站队：咸豆腐脑 / 甜豆腐脑",
            "谈恋爱更看重：顶级颜值身材 / 极致情绪价值",
            "去KTV风格：麦霸抢麦唱全场 / 角落鼓掌吃果盘",
            "熬夜战斗力：十二点就困得不行 / 越到凌晨越精神",
            "旅游偏好：特种兵打卡拉满 / 睡到自然醒躺酒店",
            "吃烧烤必点灵魂：烤羊肉串 / 烤五花肉",
            "朋友迟到半小时：表面笑嘻嘻内心记仇 / 当场疯狂发消息轰炸",
            "发朋友圈风格：精修半小时配文三字 / 几个月不发一条三天可见",
            "夏天续命靠：冰美式冰奶茶 / 空调被窝西瓜",
            "遇到尴尬场面：硬着头皮找话题救场 / 假装低头喝水看手机",
            "发工资第一件事：先存起来不动 / 先吃顿好的犒劳自己",
            "如果能选超能力：隐身术 / 瞬间移动",
            "吃披萨或大饼：先吃中间料多的 / 连边边一起吃完",
            "酒桌玩游戏策略：稳健苟住不出错 / 激进搞事拉人下水",
            "冬天洗澡难关：脱衣服进浴室那一刻 / 洗完关水出来那一刻",
            "看电影习惯：必须买爆米花可乐 / 空手进去纯看电影",
            "选工作倾向：钱多事多离家近 / 钱少事少不加班",
            "被朋友拍丑照：勒令当场删掉 / 自己存下来当表情包"
    );

    @Override
    public GameStepResult<State> onStart(GameContext ctx, List<PlayerRef> players, Instant now) {
        List<PlayerRef> shuffled = new ArrayList<>(players);
        Collections.shuffle(shuffled, new Random(ctx.random().nextLong()));

        int redCount = (shuffled.size() + 1) / 2;
        Map<String, String> nicknames = new LinkedHashMap<>();
        Map<String, Team> teamMap = new LinkedHashMap<>();

        for (int i = 0; i < shuffled.size(); i++) {
            PlayerRef p = shuffled.get(i);
            nicknames.put(p.playerId(), p.nickname());
            teamMap.put(p.playerId(), i < redCount ? Team.RED : Team.BLUE);
        }

        var picked = ctx.drawPrompt("TEAM_SYNC", DILEMMAS);
        ParsedDilemma parsed = parseDilemma(picked.text(), picked.customSubmitted());
        Instant deadline = now.plusSeconds(CHOOSE_TIMEOUT_SECONDS);

        State state = new State(
                Phase.CHOOSING,
                parsed.topic(),
                parsed.optionA(),
                parsed.optionB(),
                deadline.toEpochMilli(),
                nicknames,
                teamMap,
                Map.of(),
                null
        );
        return GameStepResult.running(state, deadline);
    }

    @Override
    public GameStepResult<State> onAction(State state, GameContext ctx, PlayerAction action, Instant now) {
        if (state.phase() != Phase.CHOOSING) {
            throw new TipsyException(ErrorCode.INVALID_STAGE, "本局已揭晓");
        }
        if (!"CHOOSE_OPTION".equalsIgnoreCase(action.actionType())) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "不支持的操作: " + action.actionType());
        }
        String pid = action.playerId();
        if (!state.nicknames().containsKey(pid)) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "你不在本局阵容中");
        }
        if (state.choices().containsKey(pid)) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "你已经锁定选择，等待队友");
        }

        String opt = action.getString("choice");
        String norm = opt == null ? "" : opt.trim().toUpperCase();
        if (!"A".equals(norm) && !"B".equals(norm)) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "请选择 A 或 B");
        }

        Map<String, String> nextChoices = new LinkedHashMap<>(state.choices());
        nextChoices.put(pid, norm);

        State updated = new State(
                Phase.CHOOSING,
                state.topic(),
                state.optionA(),
                state.optionB(),
                state.deadlineMs(),
                state.nicknames(),
                state.teams(),
                nextChoices,
                null
        );

        if (nextChoices.size() >= state.nicknames().size()) {
            return settleTeams(updated);
        }
        return GameStepResult.running(updated, Instant.ofEpochMilli(state.deadlineMs()));
    }

    @Override
    public GameStepResult<State> onTick(State state, GameContext ctx, Instant now) {
        if (state.phase() != Phase.CHOOSING) {
            return GameStepResult.unchanged(state);
        }
        if (now.toEpochMilli() >= state.deadlineMs()) {
            return settleTeams(state);
        }
        return new GameStepResult<>(state, false, false, null, List.of(), null, Instant.ofEpochMilli(state.deadlineMs()));
    }

    @Override
    public GameStepResult<State> onPlayerLeft(State state, GameContext ctx, String playerId, Instant now) {
        if (state.phase() != Phase.CHOOSING || !state.nicknames().containsKey(playerId)) {
            return GameStepResult.unchanged(state);
        }
        Map<String, String> nextNicks = new LinkedHashMap<>(state.nicknames());
        nextNicks.remove(playerId);
        Map<String, Team> nextTeams = new LinkedHashMap<>(state.teams());
        nextTeams.remove(playerId);
        Map<String, String> nextChoices = new LinkedHashMap<>(state.choices());
        nextChoices.remove(playerId);

        long redLeft = nextTeams.values().stream().filter(t -> t == Team.RED).count();
        long blueLeft = nextTeams.values().stream().filter(t -> t == Team.BLUE).count();

        // 每队至少 2 人：单人队不存在"与队友保持一致"的挑战，继续打会恒定 100% 默契度必胜
        if (redLeft < 2 || blueLeft < 2 || nextNicks.size() < 4) {
            State ended = new State(Phase.FINISHED, state.topic(), state.optionA(), state.optionB(),
                    state.deadlineMs(), nextNicks, nextTeams, nextChoices, null);
            return GameStepResult.finish(ended, "有队员离场导致分队失衡（每队至少 2 人），本局取消", List.of());
        }

        State updated = new State(
                Phase.CHOOSING, state.topic(), state.optionA(), state.optionB(),
                state.deadlineMs(), nextNicks, nextTeams, nextChoices, null
        );
        if (nextChoices.size() >= nextNicks.size()) {
            return settleTeams(updated);
        }
        return GameStepResult.running(updated, Instant.ofEpochMilli(state.deadlineMs()));
    }

    @Override
    public boolean supportsRerollPrompt() {
        return true;
    }

    @Override
    public boolean isParticipant(State state, String playerId) {
        return playerId != null && state.nicknames().containsKey(playerId);
    }

    @Override
    public GameStepResult<State> onHostRerollPrompt(State state, GameContext ctx, Instant now) {
        if (state.phase() != Phase.CHOOSING) {
            return GameStepResult.unchanged(state);
        }
        var picked = ctx.drawPrompt("TEAM_SYNC", DILEMMAS);
        ParsedDilemma parsed = parseDilemma(picked.text(), picked.customSubmitted());
        Instant nextDeadline = now.plusSeconds(CHOOSE_TIMEOUT_SECONDS);
        State rerolled = new State(
                Phase.CHOOSING,
                parsed.topic(),
                parsed.optionA(),
                parsed.optionB(),
                nextDeadline.toEpochMilli(),
                state.nicknames(),
                state.teams(),
                Map.of(),
                null
        );
        return GameStepResult.runningWithToast(
                rerolled,
                "房主换了一道新题，请重新作答",
                nextDeadline
        );
    }

    /**
     * 视角隔离：作答阶段严禁透露队友或对手选了 A 还是 B！
     */
    @Override
    public Object buildPlayerView(State state, String viewerPlayerId) {
        Team myTeam = viewerPlayerId != null ? state.teams().get(viewerPlayerId) : null;
        String myChoice = viewerPlayerId != null ? state.choices().get(viewerPlayerId) : null;
        return new PlayerView(
                state.phase().name(),
                state.topic(),
                state.optionA(),
                state.optionB(),
                state.deadlineMs(),
                myTeam != null ? myTeam.name() : null,
                myChoice,
                buildRoster(state, Team.RED),
                buildRoster(state, Team.BLUE),
                List.copyOf(state.choices().keySet()),
                state.phase() == Phase.FINISHED ? state.reveal() : null
        );
    }

    @Override
    public Object buildScreenView(State state) {
        return new ScreenView(
                state.phase().name(),
                state.topic(),
                state.optionA(),
                state.optionB(),
                state.deadlineMs(),
                buildRoster(state, Team.RED),
                buildRoster(state, Team.BLUE),
                List.copyOf(state.choices().keySet()),
                state.phase() == Phase.FINISHED ? state.reveal() : null
        );
    }

    private List<MemberDto> buildRoster(State state, Team team) {
        List<MemberDto> list = new ArrayList<>();
        state.teams().forEach((pid, t) -> {
            if (t == team) {
                String revealedChoice = state.phase() == Phase.FINISHED
                        ? state.choices().getOrDefault(pid, "TIMEOUT")
                        : null;
                list.add(new MemberDto(pid, state.nicknames().get(pid), team.name(), revealedChoice));
            }
        });
        return list;
    }

    private GameStepResult<State> settleTeams(State state) {
        TeamEval redEval = evaluateTeam(state, Team.RED);
        TeamEval blueEval = evaluateTeam(state, Team.BLUE);

        List<DrinkPenaltyEvent> penalties = new ArrayList<>();
        String losingSide;
        String summary;

        if (redEval.perfect() && blueEval.perfect()) {
            losingSide = "NONE";
            summary = "红蓝两队全员 100% 默契，全桌免罚！";
        } else if (redEval.syncRate() < blueEval.syncRate()) {
            losingSide = "RED";
            penalizeEntireTeam(state, redEval, "红队", penalties);
            summary = "红队出现内鬼分裂，红队全员喝 1 杯";
        } else if (blueEval.syncRate() < redEval.syncRate()) {
            losingSide = "BLUE";
            penalizeEntireTeam(state, blueEval, "蓝队", penalties);
            summary = "蓝队出现内鬼分裂，蓝队全员喝 1 杯";
        } else {
            // 两队分裂程度完全相同时，精准制裁两队各自的少数派叛徒/超时者
            losingSide = "TRAITORS";
            penalizeTraitorsOnly(state, redEval, "红队", penalties);
            penalizeTraitorsOnly(state, blueEval, "蓝队", penalties);
            summary = "红蓝双双分裂，两队叛徒各罚 1 杯";
        }

        RevealDto reveal = new RevealDto(
                redEval.countA(), redEval.countB(), redEval.perfect(), Math.round(redEval.syncRate() * 100),
                blueEval.countA(), blueEval.countB(), blueEval.perfect(), Math.round(blueEval.syncRate() * 100),
                losingSide,
                redEval.traitorIds(),
                blueEval.traitorIds()
        );

        State finished = new State(
                Phase.FINISHED,
                state.topic(),
                state.optionA(),
                state.optionB(),
                state.deadlineMs(),
                state.nicknames(),
                state.teams(),
                state.choices(),
                reveal
        );
        return GameStepResult.finish(finished, summary, penalties);
    }

    private void penalizeEntireTeam(State state, TeamEval eval, String teamLabel, List<DrinkPenaltyEvent> out) {
        for (String pid : eval.memberIds()) {
            boolean isTraitor = eval.traitorIds().contains(pid);
            String reason = isTraitor
                    ? teamLabel + "少数派叛徒"
                    : teamLabel + "默契失败连坐";
            out.add(DrinkPenaltyEvent.fromGame(GAME_ID, pid, null, 1.0, reason));
        }
    }

    private void penalizeTraitorsOnly(State state, TeamEval eval, String teamLabel, List<DrinkPenaltyEvent> out) {
        if (!eval.traitorIds().isEmpty()) {
            for (String pid : eval.traitorIds()) {
                out.add(DrinkPenaltyEvent.fromGame(GAME_ID, pid, null, 1.0, teamLabel + "少数派叛徒"));
            }
        } else {
            // 例如 2v2 队内 1:1 绝对平票无少数派，该队每人各罚 0.5 杯
            for (String pid : eval.memberIds()) {
                out.add(DrinkPenaltyEvent.fromGame(GAME_ID, pid, null, 0.5, teamLabel + "队内五五开分裂"));
            }
        }
    }

    private TeamEval evaluateTeam(State state, Team team) {
        List<String> members = new ArrayList<>();
        int countA = 0;
        int countB = 0;
        List<String> timeouts = new ArrayList<>();

        for (Map.Entry<String, Team> e : state.teams().entrySet()) {
            if (e.getValue() == team) {
                String pid = e.getKey();
                members.add(pid);
                String c = state.choices().get(pid);
                if ("A".equals(c)) countA++;
                else if ("B".equals(c)) countB++;
                else timeouts.add(pid);
            }
        }

        int size = Math.max(1, members.size());
        int majority = Math.max(countA, countB);
        double syncRate = (double) majority / size;
        boolean perfect = timeouts.isEmpty() && majority == size;

        List<String> traitors = new ArrayList<>(timeouts);
        if (!perfect && countA != countB) {
            String minorityOpt = countA < countB ? "A" : "B";
            for (String pid : members) {
                if (minorityOpt.equals(state.choices().get(pid))) {
                    traitors.add(pid);
                }
            }
        }

        return new TeamEval(members, countA, countB, syncRate, perfect, traitors);
    }

    private static ParsedDilemma parseDilemma(String raw, boolean isCustom) {
        String prefix = isCustom ? "【匿名投稿】" : "";
        String topicPart = "默契二选一";
        String optionsPart = raw;

        int colonIdx = raw.indexOf('：');
        if (colonIdx < 0) colonIdx = raw.indexOf(':');
        if (colonIdx > 0 && colonIdx < raw.length() - 3) {
            topicPart = raw.substring(0, colonIdx).trim();
            optionsPart = raw.substring(colonIdx + 1).trim();
        }

        String[] split = optionsPart.split("\\s*(/|vs|VS)\\s*", 2);
        if (split.length == 2 && !split[0].isBlank() && !split[1].isBlank()) {
            return new ParsedDilemma(prefix + topicPart, split[0].trim(), split[1].trim());
        }
        return new ParsedDilemma(prefix + raw, "赞同 / 选左", "反对 / 选右");
    }

    public enum Phase {
        CHOOSING,
        FINISHED
    }

    public enum Team {
        RED,
        BLUE
    }

    private record ParsedDilemma(String topic, String optionA, String optionB) {
    }

    private record TeamEval(
            List<String> memberIds,
            int countA,
            int countB,
            double syncRate,
            boolean perfect,
            List<String> traitorIds
    ) {
    }

    public record MemberDto(String playerId, String nickname, String team, String revealedChoice) {
    }

    public record RevealDto(
            int redCountA,
            int redCountB,
            boolean redPerfect,
            long redSyncPercent,
            int blueCountA,
            int blueCountB,
            boolean bluePerfect,
            long blueSyncPercent,
            String losingSide,
            List<String> redTraitorIds,
            List<String> blueTraitorIds
    ) {
    }

    public record State(
            Phase phase,
            String topic,
            String optionA,
            String optionB,
            long deadlineMs,
            Map<String, String> nicknames,
            Map<String, Team> teams,
            Map<String, String> choices,
            RevealDto reveal
    ) {
        public State {
            nicknames = Map.copyOf(nicknames);
            teams = Map.copyOf(teams);
            choices = Map.copyOf(choices);
        }
    }

    public record PlayerView(
            String phase,
            String topic,
            String optionA,
            String optionB,
            long deadlineMs,
            String myTeam,
            String myChoice,
            List<MemberDto> redTeam,
            List<MemberDto> blueTeam,
            List<String> submittedPlayerIds,
            RevealDto reveal
    ) {
    }

    public record ScreenView(
            String phase,
            String topic,
            String optionA,
            String optionB,
            long deadlineMs,
            List<MemberDto> redTeam,
            List<MemberDto> blueTeam,
            List<String> submittedPlayerIds,
            RevealDto reveal
    ) {
    }
}
