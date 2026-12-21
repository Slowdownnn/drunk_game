package com.tipsy.engine.plugin.game.bombpass;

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
        id = BombPassGame.GAME_ID,
        name = "夺命定时炸弹",
        shortRule = "按题目大声说出一个不重复的答案，立刻点击屏幕把炸弹甩给别人！炸在谁手里谁喝！",
        minPlayers = 2,
        maxPlayers = 12,
        pace = PaceTag.FAST_WARMUP,
        intensity = IntensityLevel.NORMAL
)
public class BombPassGame implements MiniGame<BombPassGame.State> {

    public static final String GAME_ID = "bomb_pass";
    public static final long MIN_FUSE_MS = 14_000L;
    public static final long MAX_FUSE_EXTRA_MS = 14_000L;
    public static final long PASS_COOLDOWN_MS = 600L;
    public static final long AWAY_HOLD_SKIP_MS = 20_000L;

    private static final List<String> TOPICS = List.of(
            "说出一种烧烤摊必点的菜",
            "说出一个不喝酒的奇葩借口",
            "说出一种带动物的四字成语",
            "说出一个三个字的歌手或乐队名",
            "说出一种火锅必涮的食材",
            "说出一句酒桌上最常听到的客套话",
            "说出一种带颜色的物品或食物",
            "说出一个大家都知道的动漫或影视角色",
            "说出一个适合请假不上班的理由",
            "说出一种酒的品牌或鸡尾酒名",
            "说出一个国内适合周末去玩的城市",
            "说出一种便利店里能买到的零食或饮料",
            "夸一下你左手边的人（词不能重复）",
            "说出一个周杰伦或陈奕迅的歌名",
            "说出一种熬夜时最想吃的夜宵",
            "说出一个以数字开头的四字成语",
            "说出一种水果的名字（不能带莓字）",
            "说出一个手机里每天都会打开的 App",
            "说出一种让人瞬间社死的尴尬场景",
            "说出一个姓氏加上明星的名字",
            "说出一种早餐店里常见的食物",
            "说出一个跟水或海有关的词语",
            "说出一种小时候玩过的童年游戏",
            "说出一个大家都听过的汽车品牌",
            "说出一道川菜或湘菜的名字",
            "说出一个让人一秒破防的加班理由",
            "说出一种奶茶店常见的配料小料",
            "说出一个带身体部位的四字成语",
            "说出一种过年回家亲戚最爱问的问题",
            "说出一个球类运动或奥运项目",
            "说出一个以“大”或“小”开头的词",
            "说出一种在KTV必点的经典老歌",
            "说出一种家里冰箱常备的东西",
            "说出一个形容人喝多了的状态词",
            "说出一种宠物或动物园里的动物",
            "说出一个让人谈恋爱上头的瞬间"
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
        List<String> ids = new ArrayList<>(active.keySet());
        List<String> onlineIds = ids.stream().filter(id -> !inactive.contains(id)).toList();
        List<String> pickPool = onlineIds.isEmpty() ? ids : onlineIds;
        String firstHolder = pickPool.get(ctx.random().nextInt(pickPool.size()));
        var prompt = ctx.drawPrompt("BOMB_PASS", TOPICS);
        String topic = prompt.customSubmitted() ? "【匿名投稿】" + prompt.text() : prompt.text();
        long fuseMs = MIN_FUSE_MS + ctx.random().nextLong(MAX_FUSE_EXTRA_MS + 1);
        long startMs = now.toEpochMilli();
        long explodeAtMs = startMs + fuseMs;
        boolean holderAway = inactive.contains(firstHolder);

        State state = new State(
                Phase.TICKING,
                topic,
                active,
                firstHolder,
                null,
                0,
                startMs,
                explodeAtMs,
                startMs + PASS_COOLDOWN_MS,
                1,
                null,
                inactive,
                holderAway ? startMs + AWAY_HOLD_SKIP_MS : 0L,
                holderAway
        );
        return GameStepResult.running(state, nextWakeup(state, startMs));
    }

    @Override
    public GameStepResult<State> onAction(State state, GameContext ctx, PlayerAction action, Instant now) {
        if (state.phase() != Phase.TICKING) {
            throw new TipsyException(ErrorCode.INVALID_STAGE, "炸弹已经引爆啦");
        }
        long nowMs = now.toEpochMilli();
        if (nowMs >= state.explodeAtMs()) {
            return explode(state);
        }
        if (!"PASS_BOMB".equalsIgnoreCase(action.actionType())) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "不支持的动作: " + action.actionType());
        }
        if (!state.holderPlayerId().equals(action.playerId())) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "炸弹不在你手里，别慌！");
        }
        if (nowMs < state.canPassAfterMs()) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "先大声喊出答案再甩炸弹！");
        }

        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        nextInactive.remove(action.playerId());

        List<String> candidates = state.activePlayers().keySet().stream()
                .filter(id -> !id.equals(state.holderPlayerId()))
                .toList();
        if (candidates.isEmpty()) {
            return explode(state);
        }

        // 优先传给前台在线玩家，避免炸弹甩给切后台暂离的人导致整桌空等
        List<String> onlineCandidates = candidates.stream().filter(id -> !nextInactive.contains(id)).toList();
        List<String> preferred = onlineCandidates.isEmpty() ? candidates : onlineCandidates;
        // 3人及以上时尽量避免立刻回弹给刚传过来的人，增加全场参与感
        if (preferred.size() > 1 && state.previousHolderId() != null) {
            List<String> nonPrev = preferred.stream()
                    .filter(id -> !id.equals(state.previousHolderId()))
                    .toList();
            if (!nonPrev.isEmpty() && ctx.random().nextInt(100) < 75) {
                preferred = nonPrev;
            }
        }
        String nextHolder = preferred.get(ctx.random().nextInt(preferred.size()));
        int tempo = computeTempoLevel(state.startedAtMs(), state.explodeAtMs(), nowMs);
        boolean nextAway = nextInactive.contains(nextHolder);

        State updated = new State(
                Phase.TICKING,
                state.topic(),
                state.activePlayers(),
                nextHolder,
                state.holderPlayerId(),
                state.passCount() + 1,
                state.startedAtMs(),
                state.explodeAtMs(),
                nowMs + PASS_COOLDOWN_MS,
                tempo,
                null,
                nextInactive,
                nextAway ? nowMs + AWAY_HOLD_SKIP_MS : 0L,
                nextAway
        );
        return GameStepResult.running(updated, nextWakeup(updated, nowMs));
    }

    @Override
    public GameStepResult<State> onTick(State state, GameContext ctx, Instant now) {
        if (state.phase() != Phase.TICKING) {
            return GameStepResult.unchanged(state);
        }
        long nowMs = now.toEpochMilli();
        if (nowMs >= state.explodeAtMs()) {
            return explode(state);
        }
        // 持弹玩家暂离满 20 秒且引信尚未燃尽：自动将炸弹传给其他在线玩家，不卡桌
        if (state.awaySkipAtMs() > 0L
                && nowMs >= state.awaySkipAtMs()
                && state.inactivePlayerIds().contains(state.holderPlayerId())) {
            List<String> candidates = state.activePlayers().keySet().stream()
                    .filter(id -> !id.equals(state.holderPlayerId()))
                    .toList();
            if (!candidates.isEmpty()) {
                List<String> onlineCandidates = candidates.stream()
                        .filter(id -> !state.inactivePlayerIds().contains(id))
                        .toList();
                List<String> pool = onlineCandidates.isEmpty() ? candidates : onlineCandidates;
                String nextHolder = pool.get(ctx.random().nextInt(pool.size()));
                boolean nextAway = state.inactivePlayerIds().contains(nextHolder);
                int newTempo = computeTempoLevel(state.startedAtMs(), state.explodeAtMs(), nowMs);
                String oldNick = state.activePlayers().getOrDefault(state.holderPlayerId(), "持弹玩家");
                String nextNick = state.activePlayers().getOrDefault(nextHolder, "下家");
                State autoPassed = new State(
                        Phase.TICKING,
                        state.topic(),
                        state.activePlayers(),
                        nextHolder,
                        state.holderPlayerId(),
                        state.passCount() + 1,
                        state.startedAtMs(),
                        state.explodeAtMs(),
                        nowMs + PASS_COOLDOWN_MS,
                        newTempo,
                        null,
                        state.inactivePlayerIds(),
                        nextAway ? nowMs + AWAY_HOLD_SKIP_MS : 0L,
                        nextAway
                );
                return GameStepResult.runningWithToast(
                        autoPassed,
                        oldNick + " 暂离超过 20 秒，炸弹已自动传给 " + nextNick,
                        nextWakeup(autoPassed, nowMs)
                );
            }
        }
        int newTempo = computeTempoLevel(state.startedAtMs(), state.explodeAtMs(), nowMs);
        Instant wakeup = nextWakeup(state, nowMs);
        if (newTempo != state.tempoLevel()) {
            State faster = new State(
                    state.phase(),
                    state.topic(),
                    state.activePlayers(),
                    state.holderPlayerId(),
                    state.previousHolderId(),
                    state.passCount(),
                    state.startedAtMs(),
                    state.explodeAtMs(),
                    state.canPassAfterMs(),
                    newTempo,
                    null,
                    state.inactivePlayerIds(),
                    state.awaySkipAtMs(),
                    state.holdAwayArmed()
            );
            return GameStepResult.running(faster, wakeup);
        }
        return new GameStepResult<>(state, false, false, null, List.of(), null, wakeup);
    }

    @Override
    public GameStepResult<State> onPlayerPresenceChanged(
            State state,
            GameContext ctx,
            String playerId,
            boolean activelyOnline,
            Instant now
    ) {
        if (state.phase() != Phase.TICKING || !state.activePlayers().containsKey(playerId)) {
            return GameStepResult.unchanged(state);
        }
        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        boolean changed = activelyOnline ? nextInactive.remove(playerId) : nextInactive.add(playerId);
        if (!changed) {
            return GameStepResult.unchanged(state);
        }
        long nowMs = now.toEpochMilli();
        long nextAwaySkip = state.awaySkipAtMs();
        boolean nextArmed = state.holdAwayArmed();
        if (playerId.equals(state.holderPlayerId())) {
            if (!activelyOnline) {
                if (!state.holdAwayArmed()) {
                    nextAwaySkip = nowMs + AWAY_HOLD_SKIP_MS;
                    nextArmed = true;
                }
            } else {
                nextAwaySkip = 0L;
            }
        }
        State updated = new State(
                state.phase(),
                state.topic(),
                state.activePlayers(),
                state.holderPlayerId(),
                state.previousHolderId(),
                state.passCount(),
                state.startedAtMs(),
                state.explodeAtMs(),
                state.canPassAfterMs(),
                state.tempoLevel(),
                state.victimPlayerId(),
                nextInactive,
                nextAwaySkip,
                nextArmed
        );
        return GameStepResult.running(updated, nextWakeup(updated, nowMs));
    }

    @Override
    public GameStepResult<State> onPlayerLeft(State state, GameContext ctx, String playerId, Instant now) {
        if (state.phase() != Phase.TICKING || !state.activePlayers().containsKey(playerId)) {
            return GameStepResult.unchanged(state);
        }
        Map<String, String> remaining = new LinkedHashMap<>(state.activePlayers());
        remaining.remove(playerId);
        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        nextInactive.remove(playerId);

        if (remaining.size() < 2) {
            State safeEnd = new State(
                    Phase.EXPLODED,
                    state.topic(),
                    remaining,
                    state.holderPlayerId(),
                    state.previousHolderId(),
                    state.passCount(),
                    state.startedAtMs(),
                    state.explodeAtMs(),
                    state.canPassAfterMs(),
                    3,
                    null,
                    nextInactive,
                    0L,
                    false
            );
            return GameStepResult.finish(safeEnd, "人数不足 2 人，炸弹已安全拆除", List.of());
        }

        if (playerId.equals(state.holderPlayerId())) {
            List<String> ids = new ArrayList<>(remaining.keySet());
            List<String> onlineIds = ids.stream().filter(id -> !nextInactive.contains(id)).toList();
            List<String> pool = onlineIds.isEmpty() ? ids : onlineIds;
            String nextHolder = pool.get(ctx.random().nextInt(pool.size()));
            long nowMs = now.toEpochMilli();
            boolean nextAway = nextInactive.contains(nextHolder);
            State transferred = new State(
                    Phase.TICKING,
                    state.topic(),
                    remaining,
                    nextHolder,
                    null,
                    state.passCount(),
                    state.startedAtMs(),
                    state.explodeAtMs(),
                    nowMs + PASS_COOLDOWN_MS,
                    state.tempoLevel(),
                    null,
                    nextInactive,
                    nextAway ? nowMs + AWAY_HOLD_SKIP_MS : 0L,
                    nextAway
            );
            return GameStepResult.runningWithToast(
                    transferred,
                    "原持弹人离线，已传给 " + remaining.get(nextHolder),
                    nextWakeup(transferred, nowMs)
            );
        }

        State updated = new State(
                state.phase(),
                state.topic(),
                remaining,
                state.holderPlayerId(),
                state.previousHolderId(),
                state.passCount(),
                state.startedAtMs(),
                state.explodeAtMs(),
                state.canPassAfterMs(),
                state.tempoLevel(),
                null,
                nextInactive,
                state.awaySkipAtMs(),
                state.holdAwayArmed()
        );
        return GameStepResult.running(updated, nextWakeup(updated, now.toEpochMilli()));
    }

    @Override
    public boolean supportsSkipTurn() {
        return true;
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
    public GameStepResult<State> onHostSkipTurn(State state, GameContext ctx, Instant now) {
        if (state.phase() != Phase.TICKING) {
            return GameStepResult.unchanged(state);
        }
        long nowMs = now.toEpochMilli();
        if (nowMs >= state.explodeAtMs()) {
            return explode(state);
        }
        List<String> candidates = state.activePlayers().keySet().stream()
                .filter(id -> !id.equals(state.holderPlayerId()))
                .toList();
        if (candidates.isEmpty()) {
            return GameStepResult.unchanged(state);
        }
        List<String> onlineCandidates = candidates.stream()
                .filter(id -> !state.inactivePlayerIds().contains(id))
                .toList();
        List<String> pool = onlineCandidates.isEmpty() ? candidates : onlineCandidates;
        String nextHolder = pool.get(ctx.random().nextInt(pool.size()));
        boolean nextAway = state.inactivePlayerIds().contains(nextHolder);
        int newTempo = computeTempoLevel(state.startedAtMs(), state.explodeAtMs(), nowMs);
        String nextNick = state.activePlayers().getOrDefault(nextHolder, "下家");
        State updated = new State(
                Phase.TICKING,
                state.topic(),
                state.activePlayers(),
                nextHolder,
                state.holderPlayerId(),
                state.passCount() + 1,
                state.startedAtMs(),
                state.explodeAtMs(),
                nowMs + PASS_COOLDOWN_MS,
                newTempo,
                null,
                state.inactivePlayerIds(),
                nextAway ? nowMs + AWAY_HOLD_SKIP_MS : 0L,
                nextAway
        );
        return GameStepResult.runningWithToast(
                updated,
                "房主将炸弹传给了 " + nextNick,
                nextWakeup(updated, nowMs)
        );
    }

    @Override
    public GameStepResult<State> onHostRerollPrompt(State state, GameContext ctx, Instant now) {
        if (state.phase() != Phase.TICKING) {
            return GameStepResult.unchanged(state);
        }
        long nowMs = now.toEpochMilli();
        if (nowMs >= state.explodeAtMs()) {
            return explode(state);
        }
        var prompt = ctx.drawPrompt("BOMB_PASS", TOPICS);
        String newTopic = prompt.customSubmitted() ? "【匿名投稿】" + prompt.text() : prompt.text();
        long newExplodeAtMs = Math.max(state.explodeAtMs(), nowMs + 8_000L);
        int newTempo = computeTempoLevel(state.startedAtMs(), newExplodeAtMs, nowMs);
        State updated = new State(
                Phase.TICKING,
                newTopic,
                state.activePlayers(),
                state.holderPlayerId(),
                state.previousHolderId(),
                state.passCount(),
                state.startedAtMs(),
                newExplodeAtMs,
                nowMs + PASS_COOLDOWN_MS,
                newTempo,
                null,
                state.inactivePlayerIds(),
                state.awaySkipAtMs(),
                state.holdAwayArmed()
        );
        return GameStepResult.runningWithToast(
                updated,
                "房主已换了一道新题",
                nextWakeup(updated, nowMs)
        );
    }

    /**
     * 视角隔离：绝不向客户端暴露 explodeAtMs，防止通过抓包或本地时钟推算精确引爆点！
     */
    @Override
    public Object buildPlayerView(State state, String viewerPlayerId) {
        boolean holding = viewerPlayerId != null && viewerPlayerId.equals(state.holderPlayerId());
        return new PlayerView(
                state.phase().name(),
                state.topic(),
                state.holderPlayerId(),
                state.activePlayers().getOrDefault(state.holderPlayerId(), "未知"),
                holding,
                state.passCount(),
                state.tempoLevel(),
                state.canPassAfterMs(),
                state.victimPlayerId(),
                state.victimPlayerId() != null ? state.activePlayers().get(state.victimPlayerId()) : null
        );
    }

    @Override
    public Object buildScreenView(State state) {
        return new ScreenView(
                state.phase().name(),
                state.topic(),
                state.holderPlayerId(),
                state.activePlayers().getOrDefault(state.holderPlayerId(), "未知"),
                state.passCount(),
                state.tempoLevel(),
                state.victimPlayerId(),
                state.victimPlayerId() != null ? state.activePlayers().get(state.victimPlayerId()) : null
        );
    }

    private GameStepResult<State> explode(State state) {
        String victimId = state.holderPlayerId();
        String victimNick = state.activePlayers().getOrDefault(victimId, "倒霉蛋");
        State exploded = new State(
                Phase.EXPLODED,
                state.topic(),
                state.activePlayers(),
                victimId,
                state.previousHolderId(),
                state.passCount(),
                state.startedAtMs(),
                state.explodeAtMs(),
                state.canPassAfterMs(),
                3,
                victimId
        );
        DrinkPenaltyEvent penalty = DrinkPenaltyEvent.fromGame(
                GAME_ID,
                victimId,
                state.previousHolderId(),
                1.0,
                "炸弹在手中引爆"
        );
        return GameStepResult.finish(exploded, "炸弹在 " + victimNick + " 手中引爆", List.of(penalty));
    }

    private static int computeTempoLevel(long startMs, long explodeMs, long nowMs) {
        long total = Math.max(1L, explodeMs - startMs);
        double ratio = (double) (nowMs - startMs) / total;
        if (ratio >= 0.75) {
            return 3;
        }
        if (ratio >= 0.45) {
            return 2;
        }
        return 1;
    }

    private static Instant nextWakeup(State state, long nowMs) {
        long total = Math.max(1L, state.explodeAtMs() - state.startedAtMs());
        // 向上取整：若向下截断，唤醒时会落在阈值比例之前（差 1ms），导致既不切档又直接跳过下一档
        long t2 = state.startedAtMs() + (long) Math.ceil(total * 0.45);
        long t3 = state.startedAtMs() + (long) Math.ceil(total * 0.75);
        long next = state.explodeAtMs();
        if (nowMs < t2) {
            next = Math.min(next, t2);
        } else if (nowMs < t3) {
            next = Math.min(next, t3);
        }
        if (state.awaySkipAtMs() > 0L && nowMs < state.awaySkipAtMs()) {
            next = Math.min(next, state.awaySkipAtMs());
        }
        return Instant.ofEpochMilli(next);
    }

    public enum Phase {
        TICKING,
        EXPLODED
    }

    public record State(
            Phase phase,
            String topic,
            Map<String, String> activePlayers,
            String holderPlayerId,
            String previousHolderId,
            int passCount,
            long startedAtMs,
            long explodeAtMs,
            long canPassAfterMs,
            int tempoLevel,
            String victimPlayerId,
            Set<String> inactivePlayerIds,
            long awaySkipAtMs,
            boolean holdAwayArmed
    ) {
        public State(
                Phase phase,
                String topic,
                Map<String, String> activePlayers,
                String holderPlayerId,
                String previousHolderId,
                int passCount,
                long startedAtMs,
                long explodeAtMs,
                long canPassAfterMs,
                int tempoLevel,
                String victimPlayerId
        ) {
            this(phase, topic, activePlayers, holderPlayerId, previousHolderId, passCount,
                    startedAtMs, explodeAtMs, canPassAfterMs, tempoLevel, victimPlayerId,
                    Set.of(), 0L, false);
        }

        public State {
            activePlayers = Map.copyOf(activePlayers);
            inactivePlayerIds = inactivePlayerIds == null ? Set.of() : Set.copyOf(inactivePlayerIds);
        }
    }

    public record PlayerView(
            String phase,
            String topic,
            String holderPlayerId,
            String holderNickname,
            boolean isHoldingBomb,
            int passCount,
            int tempoLevel,
            long canPassAfterMs,
            String victimPlayerId,
            String victimNickname
    ) {
    }

    public record ScreenView(
            String phase,
            String topic,
            String holderPlayerId,
            String holderNickname,
            int passCount,
            int tempoLevel,
            String victimPlayerId,
            String victimNickname
    ) {
    }
}
