package com.tipsy.engine.plugin.game.highlow;

import com.tipsy.engine.common.TipsyException;
import com.tipsy.engine.spi.GameContext;
import com.tipsy.engine.spi.PlayerAction;
import com.tipsy.engine.spi.PlayerRef;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HighLowGameTest {

    private final HighLowGame game = new HighLowGame();
    private final Instant t0 = Instant.parse("2026-12-10T12:00:00Z");

    private GameContext ctx() {
        return new GameContext("8866", 1, Map.of(), new Random(2026));
    }

    private List<PlayerRef> players(int n) {
        List<PlayerRef> list = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            list.add(new PlayerRef("p" + i, "玩家" + i, i, true));
        }
        return list;
    }

    @Test
    void normalCompletion_hitAccumulatesPotAndPassTurnTransfersToNextPlayer() {
        GameContext c = ctx();
        var start = game.onStart(c, players(2), t0);
        String first = start.state().currentTurnPlayerId();
        String second = first.equals("p1") ? "p2" : "p1";

        HighLowGame.PokerCard top = start.state().currentCard();
        HighLowGame.PokerCard nextInDeck = start.state().remainingDeck().getFirst();
        // Pick guaranteed winning guess against top
        String winningChoice = nextInDeck.rank() > top.rank()
                ? "HIGHER"
                : (nextInDeck.rank() < top.rank() ? "LOWER" : "EQUAL");

        var afterHit = game.onAction(start.state(), c,
                new PlayerAction(first, "GUESS", Map.of("choice", winningChoice)), t0.plusSeconds(2));

        assertThat(afterHit.finished()).isFalse();
        assertThat(afterHit.state().potUnits()).isGreaterThan(HighLowGame.INITIAL_POT);

        // If not EQUAL (which auto-passes), test manual PASS_TURN
        if (!"EQUAL".equals(winningChoice)) {
            var passed = game.onAction(afterHit.state(), c,
                    new PlayerAction(first, "PASS_TURN", Map.of()), t0.plusSeconds(3));
            assertThat(passed.finished()).isFalse();
            assertThat(passed.state().currentTurnPlayerId()).isEqualTo(second);

            // Second player makes guaranteed losing guess without violating extreme-card guardrails
            HighLowGame.PokerCard cur = passed.state().currentCard();
            HighLowGame.PokerCard nextCard = passed.state().remainingDeck().getFirst();
            String losingChoice;
            if (nextCard.rank() == cur.rank()) {
                losingChoice = cur.rank() < HighLowGame.MAX_RANK ? "HIGHER" : "LOWER";
            } else if (nextCard.rank() > cur.rank()) {
                losingChoice = cur.rank() > HighLowGame.MIN_RANK ? "LOWER" : "EQUAL";
            } else {
                losingChoice = cur.rank() < HighLowGame.MAX_RANK ? "HIGHER" : "EQUAL";
            }
            var busted = game.onAction(passed.state(), c,
                    new PlayerAction(second, "GUESS", Map.of("choice", losingChoice)), t0.plusSeconds(4));

            assertThat(busted.finished()).isTrue();
            assertThat(busted.penalties()).hasSize(1);
            assertThat(busted.penalties().getFirst().targetPlayerId()).isEqualTo(second);
            assertThat(busted.penalties().getFirst().baseUnits()).isGreaterThanOrEqualTo(1.0);
        }
    }

    @Test
    void rankScaleA1ToK13_extremeGuardrailsAndStepLogRelationsWork() {
        GameContext c = ctx();
        var start = game.onStart(c, players(2), t0);

        List<HighLowGame.PokerCard> allCards = new ArrayList<>();
        allCards.add(start.state().currentCard());
        allCards.addAll(start.state().remainingDeck());
        assertThat(allCards).hasSize(52);
        assertThat(allCards).allSatisfy(card ->
                assertThat(card.rank()).isBetween(HighLowGame.MIN_RANK, HighLowGame.MAX_RANK)
        );
        assertThat(allCards.stream().filter(card -> card.rank() == 1).map(HighLowGame.PokerCard::label).distinct())
                .containsExactly("A");
        assertThat(allCards.stream().filter(card -> card.rank() == 13).map(HighLowGame.PokerCard::label).distinct())
                .containsExactly("K");

        HighLowGame.PokerCard ace = new HighLowGame.PokerCard(1, "A", "♣");
        HighLowGame.PokerCard two = new HighLowGame.PokerCard(2, "2", "♣");
        HighLowGame.PokerCard king = new HighLowGame.PokerCard(13, "K", "♠");
        HighLowGame.PokerCard aceHearts = new HighLowGame.PokerCard(1, "A", "♥");

        HighLowGame.State atAce = new HighLowGame.State(
                HighLowGame.Phase.PLAYING, List.of("p1", "p2"), Map.of("p1", "甲", "p2", "乙"),
                "p1", ace, null, List.of(two, king),
                HighLowGame.INITIAL_POT, 0, 0, t0.plusSeconds(25).toEpochMilli(),
                List.of(), null, null
        );
        assertThatThrownBy(() -> game.onAction(atAce, c,
                new PlayerAction("p1", "GUESS", Map.of("choice", "LOWER")), t0.plusSeconds(1)))
                .isInstanceOf(TipsyException.class);

        var aceHigherTwo = game.onAction(atAce, c,
                new PlayerAction("p1", "GUESS", Map.of("choice", "HIGHER")), t0.plusSeconds(2));
        assertThat(aceHigherTwo.finished()).isFalse();
        assertThat(aceHigherTwo.state().recentSteps().getLast().relation()).isEqualTo("<");
        assertThat(aceHigherTwo.state().recentSteps().getLast().hitPost()).isFalse();

        HighLowGame.State atKing = new HighLowGame.State(
                HighLowGame.Phase.PLAYING, List.of("p1", "p2"), Map.of("p1", "甲", "p2", "乙"),
                "p1", king, null, List.of(two, ace),
                HighLowGame.INITIAL_POT, 0, 0, t0.plusSeconds(25).toEpochMilli(),
                List.of(), null, null
        );
        assertThatThrownBy(() -> game.onAction(atKing, c,
                new PlayerAction("p1", "GUESS", Map.of("choice", "HIGHER")), t0.plusSeconds(1)))
                .isInstanceOf(TipsyException.class);

        var kingHigherFail = game.onAction(atKing, c,
                new PlayerAction("p1", "GUESS", Map.of("choice", "LOWER")), t0.plusSeconds(2));
        assertThat(kingHigherFail.finished()).isFalse();
        assertThat(kingHigherFail.state().recentSteps().getLast().relation()).isEqualTo(">");

        HighLowGame.State equalPostState = new HighLowGame.State(
                HighLowGame.Phase.PLAYING, List.of("p1", "p2"), Map.of("p1", "甲", "p2", "乙"),
                "p1", ace, null, List.of(aceHearts),
                HighLowGame.INITIAL_POT, 0, 0, t0.plusSeconds(25).toEpochMilli(),
                List.of(), null, null
        );
        var postBust = game.onAction(equalPostState, c,
                new PlayerAction("p1", "GUESS", Map.of("choice", "HIGHER")), t0.plusSeconds(2));
        assertThat(postBust.finished()).isTrue();
        HighLowGame.StepLog bustStep = postBust.state().recentSteps().getLast();
        assertThat(bustStep.relation()).isEqualTo("=");
        assertThat(bustStep.hitPost()).isTrue();
        assertThat(bustStep.success()).isFalse();
    }

    @Test
    void playerCountBoundaries_min2AndMax12Supported() {
        assertThat(game.onStart(ctx(), players(2), t0).state().turnOrder()).hasSize(2);
        assertThat(game.onStart(ctx(), players(12), t0).state().turnOrder()).hasSize(12);
    }

    @Test
    void playerLeftMidRound_advancesTurnCleanlyWithoutDeadlock() {
        GameContext c = ctx();
        var start = game.onStart(c, players(3), t0);
        String turnPlayer = start.state().currentTurnPlayerId();

        var afterLeft = game.onPlayerLeft(start.state(), c, turnPlayer, t0.plusSeconds(4));
        assertThat(afterLeft.finished()).isFalse();
        assertThat(afterLeft.state().turnOrder()).doesNotContain(turnPlayer);
        assertThat(afterLeft.state().currentTurnPlayerId()).isNotEqualTo(turnPlayer);
    }

    @Test
    void illegalMoves_wrongTurnAndPassBeforeHitAreRejected() {
        GameContext c = ctx();
        var start = game.onStart(c, players(2), t0);
        String first = start.state().currentTurnPlayerId();
        String other = first.equals("p1") ? "p2" : "p1";

        assertThatThrownBy(() -> game.onAction(start.state(), c,
                new PlayerAction(other, "GUESS", Map.of("choice", "HIGHER")), t0.plusSeconds(1)))
                .isInstanceOf(TipsyException.class);

        // Cannot PASS_TURN without at least 1 hit in current turn
        assertThatThrownBy(() -> game.onAction(start.state(), c,
                new PlayerAction(first, "PASS_TURN", Map.of()), t0.plusSeconds(1)))
                .isInstanceOf(TipsyException.class);
    }

    @Test
    void viewIsolation_neverExposesRemainingDeckOrderToPlayersOrDisplay() {
        var start = game.onStart(ctx(), players(2), t0);
        Object pView = game.buildPlayerView(start.state(), "p1");
        Object sView = game.buildScreenView(start.state());

        List<String> pFields = Arrays.stream(pView.getClass().getRecordComponents())
                .map(RecordComponent::getName).toList();
        List<String> sFields = Arrays.stream(sView.getClass().getRecordComponents())
                .map(RecordComponent::getName).toList();

        assertThat(pFields).doesNotContain("remainingDeck");
        assertThat(sFields).doesNotContain("remainingDeck");
    }
}
