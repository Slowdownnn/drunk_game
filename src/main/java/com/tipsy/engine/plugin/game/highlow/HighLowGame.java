package com.tipsy.engine.plugin.game.highlow;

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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.random.RandomGenerator;

@Component
@GameMeta(
        id = HighLowGame.GAME_ID,
        name = "高低牌滚雪球",
        shortRule = "A最小、K最大。猜下一张更大或更小，猜对可继续养肥酒池或甩给下家，猜错包圆全池！",
        minPlayers = 2,
        maxPlayers = 12,
        pace = PaceTag.LIGHT_STRATEGY,
        intensity = IntensityLevel.NORMAL
)
public class HighLowGame implements MiniGame<HighLowGame.State> {

    public static final String GAME_ID = "high_low";
    public static final int MIN_RANK = 1;
    public static final int MAX_RANK = 13;
    public static final double INITIAL_POT = 0.5;
    public static final double STEP_POT = 0.5;
    public static final double EQUAL_HIT_BONUS = 1.5;
    public static final double MAX_POT = 4.0;
    public static final long TURN_TIMEOUT_SECONDS = 25L;
    public static final long AWAY_TURN_TIMEOUT_SECONDS = 20L;

    private static final List<String> SUITS = List.of("♠", "♥", "♣", "♦");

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

        List<PokerCard> deck = buildShuffledDeck(ctx.random(), null);
        PokerCard firstCard = deck.removeFirst();
        List<String> onlinePool = turnOrder.stream().filter(id -> !inactive.contains(id)).toList();
        List<String> pickPool = onlinePool.isEmpty() ? turnOrder : onlinePool;
        String firstPlayer = pickPool.get(ctx.random().nextInt(pickPool.size()));
        boolean firstIsAway = inactive.contains(firstPlayer);
        Instant deadline = now.plusSeconds(firstIsAway ? AWAY_TURN_TIMEOUT_SECONDS : TURN_TIMEOUT_SECONDS);

        State state = new State(
                Phase.PLAYING,
                turnOrder,
                nicknames,
                firstPlayer,
                firstCard,
                null,
                deck,
                INITIAL_POT,
                0,
                0,
                deadline.toEpochMilli(),
                List.of(),
                null,
                null,
                inactive,
                firstIsAway
        );
        return GameStepResult.running(state, deadline);
    }

    @Override
    public GameStepResult<State> onAction(State state, GameContext ctx, PlayerAction action, Instant now) {
        if (state.phase() != Phase.PLAYING) {
            throw new TipsyException(ErrorCode.INVALID_STAGE, "本局已结算");
        }
        if (!state.currentTurnPlayerId().equals(action.playerId())) {
            String turnName = state.nicknames().getOrDefault(state.currentTurnPlayerId(), "其他玩家");
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "当前轮到 " + turnName);
        }

        String type = action.actionType() == null ? "" : action.actionType().trim().toUpperCase();
        return switch (type) {
            case "GUESS" -> handleGuess(state, ctx, action, now);
            case "PASS_TURN" -> handlePassTurn(state, action.playerId(), now);
            default -> throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "不支持的操作: " + type);
        };
    }

    @Override
    public GameStepResult<State> onTick(State state, GameContext ctx, Instant now) {
        if (state.phase() != Phase.PLAYING) {
            return GameStepResult.unchanged(state);
        }
        if (now.toEpochMilli() >= state.turnDeadlineMs()) {
            String offenderId = state.currentTurnPlayerId();
            String offenderNick = state.nicknames().getOrDefault(offenderId, "超时玩家");
            // 暂离玩家轮到操作等满 20 秒未回来：自动跳过回合交给下家，绝不卡桌或误炸全桌酒池
            if (state.inactivePlayerIds().contains(offenderId) && state.turnOrder().size() >= 2) {
                String nextPlayer = pickNextTurnPlayer(state.turnOrder(), offenderId, state.inactivePlayerIds(), true);
                boolean nextIsAway = state.inactivePlayerIds().contains(nextPlayer);
                Instant nextDeadline = now.plusSeconds(nextIsAway ? AWAY_TURN_TIMEOUT_SECONDS : TURN_TIMEOUT_SECONDS);
                String nextPrevActor = state.currentTurnHits() > 0 ? offenderId : state.previousActorId();
                State skipped = new State(
                        Phase.PLAYING,
                        state.turnOrder(),
                        state.nicknames(),
                        nextPlayer,
                        state.currentCard(),
                        null,
                        state.remainingDeck(),
                        state.potUnits(),
                        state.streak(),
                        0,
                        nextDeadline.toEpochMilli(),
                        state.recentSteps(),
                        null,
                        nextPrevActor,
                        state.inactivePlayerIds(),
                        nextIsAway
                );
                return GameStepResult.runningWithToast(
                        skipped,
                        offenderNick + " 暂离超过 20 秒，已自动跳过回合",
                        nextDeadline
                );
            }

            State exploded = new State(
                    Phase.EXPLODED,
                    state.turnOrder(),
                    state.nicknames(),
                    offenderId,
                    state.currentCard(),
                    null,
                    state.remainingDeck(),
                    state.potUnits(),
                    state.streak(),
                    state.currentTurnHits(),
                    state.turnDeadlineMs(),
                    state.recentSteps(),
                    offenderId,
                    state.previousActorId(),
                    state.inactivePlayerIds(),
                    state.turnAwayExtended()
            );
            DrinkPenaltyEvent penalty = DrinkPenaltyEvent.fromGame(
                    GAME_ID,
                    offenderId,
                    state.previousActorId(),
                    state.potUnits(),
                    "出牌超时 · 包圆酒池"
            );
            return GameStepResult.finish(exploded, offenderNick + " 超时包圆酒池", List.of(penalty));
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
        if (state.phase() != Phase.PLAYING || !state.turnOrder().contains(playerId)) {
            return GameStepResult.unchanged(state);
        }
        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        boolean changed = activelyOnline ? nextInactive.remove(playerId) : nextInactive.add(playerId);
        if (!changed) {
            return GameStepResult.unchanged(state);
        }

        long nextDeadlineMs = state.turnDeadlineMs();
        boolean nextExtended = state.turnAwayExtended();
        if (!activelyOnline && playerId.equals(state.currentTurnPlayerId()) && !state.turnAwayExtended()) {
            nextDeadlineMs = now.plusSeconds(AWAY_TURN_TIMEOUT_SECONDS).toEpochMilli();
            nextExtended = true;
        }

        State updated = new State(
                Phase.PLAYING,
                state.turnOrder(),
                state.nicknames(),
                state.currentTurnPlayerId(),
                state.currentCard(),
                state.fatalDrawnCard(),
                state.remainingDeck(),
                state.potUnits(),
                state.streak(),
                state.currentTurnHits(),
                nextDeadlineMs,
                state.recentSteps(),
                state.loserPlayerId(),
                state.previousActorId(),
                nextInactive,
                nextExtended
        );
        return GameStepResult.running(updated, Instant.ofEpochMilli(nextDeadlineMs));
    }

    @Override
    public GameStepResult<State> onPlayerLeft(State state, GameContext ctx, String playerId, Instant now) {
        if (state.phase() != Phase.PLAYING || !state.turnOrder().contains(playerId)) {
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
                    Phase.EXPLODED, nextOrder, nextNicks,
                    nextOrder.isEmpty() ? null : nextOrder.getFirst(),
                    state.currentCard(), null, state.remainingDeck(),
                    state.potUnits(), state.streak(), 0,
                    state.turnDeadlineMs(), state.recentSteps(), null, null,
                    nextInactive, false
            );
            return GameStepResult.finish(ended, "在线人数不足 2 人，本局取消", List.of());
        }

        boolean wasTurn = playerId.equals(state.currentTurnPlayerId());
        String nextTurn = wasTurn ? nextOrder.get(oldIdx % nextOrder.size()) : state.currentTurnPlayerId();
        int nextHits = wasTurn ? 0 : state.currentTurnHits();
        boolean nextAway = nextInactive.contains(nextTurn);
        long nextDeadline = wasTurn
                ? now.plusSeconds(nextAway ? AWAY_TURN_TIMEOUT_SECONDS : TURN_TIMEOUT_SECONDS).toEpochMilli()
                : state.turnDeadlineMs();
        boolean nextExtended = wasTurn ? nextAway : state.turnAwayExtended();

        State updated = new State(
                Phase.PLAYING, nextOrder, nextNicks, nextTurn,
                state.currentCard(), null, state.remainingDeck(),
                state.potUnits(), state.streak(), nextHits,
                nextDeadline, state.recentSteps(), null, state.previousActorId(),
                nextInactive, nextExtended
        );
        return GameStepResult.running(updated, Instant.ofEpochMilli(nextDeadline));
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
        if (state.phase() != Phase.PLAYING || state.turnOrder().size() < 2) {
            return GameStepResult.unchanged(state);
        }
        String skippedId = state.currentTurnPlayerId();
        String skippedNick = state.nicknames().getOrDefault(skippedId, "当前玩家");
        String nextPlayer = pickNextTurnPlayer(state.turnOrder(), skippedId, state.inactivePlayerIds(), true);
        boolean nextIsAway = state.inactivePlayerIds().contains(nextPlayer);
        Instant nextDeadline = now.plusSeconds(nextIsAway ? AWAY_TURN_TIMEOUT_SECONDS : TURN_TIMEOUT_SECONDS);
        String nextPrevActor = state.currentTurnHits() > 0 ? skippedId : state.previousActorId();
        State skipped = new State(
                Phase.PLAYING,
                state.turnOrder(),
                state.nicknames(),
                nextPlayer,
                state.currentCard(),
                null,
                state.remainingDeck(),
                state.potUnits(),
                state.streak(),
                0,
                nextDeadline.toEpochMilli(),
                state.recentSteps(),
                null,
                nextPrevActor,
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
     * 视角隔离：严禁将 remainingDeck 剩余牌序暴露给客户端或公屏！
     */
    @Override
    public Object buildPlayerView(State state, String viewerPlayerId) {
        boolean isMyTurn = viewerPlayerId != null && viewerPlayerId.equals(state.currentTurnPlayerId());
        return new PlayerView(
                state.phase().name(),
                state.currentTurnPlayerId(),
                state.nicknames().getOrDefault(state.currentTurnPlayerId(), ""),
                isMyTurn,
                isMyTurn && state.currentTurnHits() >= 1,
                state.currentCard(),
                state.fatalDrawnCard(),
                MIN_RANK,
                MAX_RANK,
                state.remainingDeck().size(),
                state.potUnits(),
                state.streak(),
                state.currentTurnHits(),
                state.turnDeadlineMs(),
                state.recentSteps(),
                state.loserPlayerId()
        );
    }

    @Override
    public Object buildScreenView(State state) {
        return new ScreenView(
                state.phase().name(),
                state.currentTurnPlayerId(),
                state.nicknames().getOrDefault(state.currentTurnPlayerId(), ""),
                state.currentCard(),
                state.fatalDrawnCard(),
                MIN_RANK,
                MAX_RANK,
                state.remainingDeck().size(),
                state.potUnits(),
                state.streak(),
                state.currentTurnHits(),
                state.turnDeadlineMs(),
                state.recentSteps(),
                state.loserPlayerId()
        );
    }

    private GameStepResult<State> handleGuess(State state, GameContext ctx, PlayerAction action, Instant now) {
        String rawChoice = action.getString("choice");
        String choice = rawChoice == null ? "" : rawChoice.trim().toUpperCase();
        if (!"HIGHER".equals(choice) && !"LOWER".equals(choice) && !"EQUAL".equals(choice)) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "请选择 HIGHER、LOWER 或 EQUAL");
        }

        PokerCard prevCard = state.currentCard();
        if ("HIGHER".equals(choice) && prevCard.rank() >= MAX_RANK) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "当前已是最大牌 K，不能再猜更大");
        }
        if ("LOWER".equals(choice) && prevCard.rank() <= MIN_RANK) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "当前已是最小牌 A，不能再猜更小");
        }

        List<PokerCard> mutableDeck = new ArrayList<>(state.remainingDeck());
        if (mutableDeck.isEmpty()) {
            mutableDeck = buildShuffledDeck(ctx.random(), state.currentCard());
        }
        PokerCard drawn = mutableDeck.removeFirst();

        boolean hit = switch (choice) {
            case "HIGHER" -> drawn.rank() > prevCard.rank();
            case "LOWER" -> drawn.rank() < prevCard.rank();
            case "EQUAL" -> drawn.rank() == prevCard.rank();
            default -> false;
        };

        String actorId = action.playerId();
        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        nextInactive.remove(actorId);
        String actorNick = state.nicknames().getOrDefault(actorId, "玩家");
        String choiceLabel = switch (choice) {
            case "HIGHER" -> "猜大";
            case "LOWER" -> "猜小";
            default -> "搏撞柱";
        };
        String relation = prevCard.rank() < drawn.rank() ? "<" : (prevCard.rank() > drawn.rank() ? ">" : "=");
        boolean hitPost = drawn.rank() == prevCard.rank() && !"EQUAL".equals(choice);

        List<StepLog> nextLogs = new ArrayList<>(state.recentSteps());
        nextLogs.add(new StepLog(
                actorNick, choice, choiceLabel,
                prevCard.display(), drawn.display(),
                prevCard.rank(), drawn.rank(),
                relation, hit, hitPost
        ));
        while (nextLogs.size() > 6) {
            nextLogs.removeFirst();
        }

        if (hit) {
            double gain = "EQUAL".equals(choice) ? EQUAL_HIT_BONUS : STEP_POT;
            double nextPot = Math.min(MAX_POT, Math.round((state.potUnits() + gain) * 10.0) / 10.0);
            int nextStreak = state.streak() + 1;

            // 若搏撞柱命中，直接酒池暴涨并自动甩锅给下家！
            if ("EQUAL".equals(choice)) {
                int idx = state.turnOrder().indexOf(actorId);
                String nextPlayer = state.turnOrder().get((idx + 1) % state.turnOrder().size());
                boolean nextIsAway = nextInactive.contains(nextPlayer);
                Instant nextDeadline = now.plusSeconds(nextIsAway ? AWAY_TURN_TIMEOUT_SECONDS : TURN_TIMEOUT_SECONDS);
                State autoPassed = new State(
                        Phase.PLAYING, state.turnOrder(), state.nicknames(),
                        nextPlayer, drawn, null, mutableDeck,
                        nextPot, nextStreak, 0,
                        nextDeadline.toEpochMilli(), nextLogs, null, actorId,
                        nextInactive, nextIsAway
                );
                return GameStepResult.runningWithToast(
                        autoPassed,
                        actorNick + " 神猜撞柱命中！酒池涨至 " + nextPot + " 杯并传给下家",
                        nextDeadline
                );
            }

            Instant nextDeadline = now.plusSeconds(TURN_TIMEOUT_SECONDS);
            State continued = new State(
                    Phase.PLAYING, state.turnOrder(), state.nicknames(),
                    actorId, drawn, null, mutableDeck,
                    nextPot, nextStreak, state.currentTurnHits() + 1,
                    nextDeadline.toEpochMilli(), nextLogs, null, state.previousActorId(),
                    nextInactive, false
            );
            return GameStepResult.running(continued, nextDeadline);
        }

        // 猜错或意外撞柱 -> 引爆酒池！
        double finalPot = hitPost
                ? Math.min(MAX_POT, Math.round((state.potUnits() + STEP_POT) * 10.0) / 10.0)
                : state.potUnits();

        State exploded = new State(
                Phase.EXPLODED, state.turnOrder(), state.nicknames(),
                actorId, prevCard, drawn, mutableDeck,
                finalPot, state.streak(), state.currentTurnHits(),
                state.turnDeadlineMs(), nextLogs, actorId, state.previousActorId(),
                nextInactive, false
        );

        String reason;
        if (hitPost) {
            reason = String.format("翻出 %s 与 %s 同点撞柱 · 包圆酒池", drawn.display(), prevCard.display());
        } else if ("EQUAL".equals(choice)) {
            reason = String.format("搏撞柱未中（%s %s %s）· 包圆酒池", prevCard.display(), relation, drawn.display());
        } else {
            String actualDir = drawn.rank() > prevCard.rank() ? "更大" : "更小";
            reason = String.format("%s，实际 %s %s · 包圆酒池", choiceLabel, drawn.display(), actualDir);
        }
        DrinkPenaltyEvent penalty = DrinkPenaltyEvent.fromGame(
                GAME_ID,
                actorId,
                state.previousActorId(),
                finalPot,
                reason
        );
        return GameStepResult.finish(exploded, actorNick + " 包圆酒池", List.of(penalty));
    }

    private GameStepResult<State> handlePassTurn(State state, String actorId, Instant now) {
        if (state.currentTurnHits() < 1) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "本回合至少先猜中 1 次才能甩给下家");
        }
        Set<String> nextInactive = new LinkedHashSet<>(state.inactivePlayerIds());
        nextInactive.remove(actorId);
        int idx = state.turnOrder().indexOf(actorId);
        String nextPlayer = state.turnOrder().get((idx + 1) % state.turnOrder().size());
        boolean nextIsAway = nextInactive.contains(nextPlayer);
        Instant nextDeadline = now.plusSeconds(nextIsAway ? AWAY_TURN_TIMEOUT_SECONDS : TURN_TIMEOUT_SECONDS);

        State passed = new State(
                Phase.PLAYING, state.turnOrder(), state.nicknames(),
                nextPlayer, state.currentCard(), null, state.remainingDeck(),
                state.potUnits(), state.streak(), 0,
                nextDeadline.toEpochMilli(), state.recentSteps(), null, actorId,
                nextInactive, nextIsAway
        );
        return GameStepResult.running(passed, nextDeadline);
    }

    private static String pickNextTurnPlayer(
            List<String> turnOrder,
            String currentId,
            Set<String> inactiveIds,
            boolean preferActiveOnline
    ) {
        int size = turnOrder.size();
        int idx = Math.max(0, turnOrder.indexOf(currentId));
        if (preferActiveOnline) {
            for (int step = 1; step < size; step++) {
                String candidate = turnOrder.get((idx + step) % size);
                if (!inactiveIds.contains(candidate)) {
                    return candidate;
                }
            }
        }
        return turnOrder.get((idx + 1) % size);
    }

    private static List<PokerCard> buildShuffledDeck(RandomGenerator random, PokerCard exclude) {
        List<PokerCard> cards = new ArrayList<>(52);
        for (String suit : SUITS) {
            for (int r = MIN_RANK; r <= MAX_RANK; r++) {
                PokerCard c = new PokerCard(r, rankLabel(r), suit);
                if (exclude == null || !(c.rank() == exclude.rank() && c.suit().equals(exclude.suit()))) {
                    cards.add(c);
                }
            }
        }
        Collections.shuffle(cards, new Random(random.nextLong()));
        return cards;
    }

    private static String rankLabel(int rank) {
        return switch (rank) {
            case 1 -> "A";
            case 11 -> "J";
            case 12 -> "Q";
            case 13 -> "K";
            default -> String.valueOf(rank);
        };
    }

    public enum Phase {
        PLAYING,
        EXPLODED
    }

    public record PokerCard(int rank, String label, String suit) {
        public boolean isRed() {
            return "♥".equals(suit) || "♦".equals(suit);
        }

        public String display() {
            return suit + label;
        }
    }

    public record StepLog(
            String nickname,
            String choice,
            String choiceLabel,
            String fromCard,
            String toCard,
            int fromRank,
            int toRank,
            String relation,
            boolean success,
            boolean hitPost
    ) {
    }

    public record State(
            Phase phase,
            List<String> turnOrder,
            Map<String, String> nicknames,
            String currentTurnPlayerId,
            PokerCard currentCard,
            PokerCard fatalDrawnCard,
            List<PokerCard> remainingDeck,
            double potUnits,
            int streak,
            int currentTurnHits,
            long turnDeadlineMs,
            List<StepLog> recentSteps,
            String loserPlayerId,
            String previousActorId,
            Set<String> inactivePlayerIds,
            boolean turnAwayExtended
    ) {
        public State(
                Phase phase,
                List<String> turnOrder,
                Map<String, String> nicknames,
                String currentTurnPlayerId,
                PokerCard currentCard,
                PokerCard fatalDrawnCard,
                List<PokerCard> remainingDeck,
                double potUnits,
                int streak,
                int currentTurnHits,
                long turnDeadlineMs,
                List<StepLog> recentSteps,
                String loserPlayerId,
                String previousActorId
        ) {
            this(phase, turnOrder, nicknames, currentTurnPlayerId, currentCard, fatalDrawnCard,
                    remainingDeck, potUnits, streak, currentTurnHits, turnDeadlineMs, recentSteps,
                    loserPlayerId, previousActorId, Set.of(), false);
        }

        public State {
            turnOrder = List.copyOf(turnOrder);
            nicknames = Map.copyOf(nicknames);
            remainingDeck = List.copyOf(remainingDeck);
            recentSteps = List.copyOf(recentSteps);
            inactivePlayerIds = inactivePlayerIds == null ? Set.of() : Set.copyOf(inactivePlayerIds);
        }
    }

    public record PlayerView(
            String phase,
            String currentTurnPlayerId,
            String currentTurnNickname,
            boolean isMyTurn,
            boolean canPassTurn,
            PokerCard currentCard,
            PokerCard fatalDrawnCard,
            int minRank,
            int maxRank,
            int remainingDeckCount,
            double potUnits,
            int streak,
            int currentTurnHits,
            long turnDeadlineMs,
            List<StepLog> recentSteps,
            String loserPlayerId
    ) {
    }

    public record ScreenView(
            String phase,
            String currentTurnPlayerId,
            String currentTurnNickname,
            PokerCard currentCard,
            PokerCard fatalDrawnCard,
            int minRank,
            int maxRank,
            int remainingDeckCount,
            double potUnits,
            int streak,
            int currentTurnHits,
            long turnDeadlineMs,
            List<StepLog> recentSteps,
            String loserPlayerId
    ) {
    }
}
