package com.tipsy.engine.plugin.game.greedycup;

import com.tipsy.engine.common.TipsyException;
import com.tipsy.engine.spi.GameContext;
import com.tipsy.engine.spi.PlayerAction;
import com.tipsy.engine.spi.PlayerRef;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GreedyCupGameTest {

    private final GreedyCupGame game = new GreedyCupGame();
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
    void normalCompletion_pouringPassesTurnAndCrossingThresholdPenalizesPourer() {
        GameContext c = ctx();
        var start = game.onStart(c, players(2), t0);
        String first = start.state().currentTurnPlayerId();
        String second = first.equals("p1") ? "p2" : "p1";

        // First player taps briefly (200ms -> min 4 units, safe below 55)
        var s1 = game.onAction(start.state(), c,
                new PlayerAction(first, "START_POUR", Map.of()), t0.plusSeconds(1));
        var s2 = game.onAction(s1.state(), c,
                new PlayerAction(first, "STOP_POUR", Map.of("holdMs", 200L)), t0.plusMillis(1200));

        assertThat(s2.finished()).isFalse();
        assertThat(s2.state().currentTurnPlayerId()).isEqualTo(second);
        assertThat(s2.state().currentLevel()).isGreaterThanOrEqualTo(GreedyCupGame.MIN_POUR_UNITS);

        // Second player holds too long (5000ms -> +90 units -> guaranteed >= 100 >= secretThreshold)
        var s3 = game.onAction(s2.state(), c,
                new PlayerAction(second, "POUR", Map.of("holdMs", 5000L)), t0.plusSeconds(6));

        assertThat(s3.finished()).isTrue();
        assertThat(s3.penalties()).hasSize(1);
        assertThat(s3.penalties().getFirst().targetPlayerId()).isEqualTo(second);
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

        var pouring = game.onAction(start.state(), c,
                new PlayerAction(turnPlayer, "START_POUR", Map.of()), t0.plusSeconds(1));
        var afterLeft = game.onPlayerLeft(pouring.state(), c, turnPlayer, t0.plusSeconds(2));

        assertThat(afterLeft.finished()).isFalse();
        assertThat(afterLeft.state().pouring()).isFalse();
        assertThat(afterLeft.state().currentTurnPlayerId()).isNotEqualTo(turnPlayer);
        assertThat(afterLeft.state().turnOrder()).doesNotContain(turnPlayer);
    }

    @Test
    void illegalMoves_wrongTurnAndMissingHoldMsRejected() {
        GameContext c = ctx();
        var start = game.onStart(c, players(2), t0);
        String first = start.state().currentTurnPlayerId();
        String other = first.equals("p1") ? "p2" : "p1";

        assertThatThrownBy(() -> game.onAction(start.state(), c,
                new PlayerAction(other, "START_POUR", Map.of()), t0.plusSeconds(1)))
                .isInstanceOf(TipsyException.class);

        assertThatThrownBy(() -> game.onAction(start.state(), c,
                new PlayerAction(first, "STOP_POUR", Map.of()), t0.plusSeconds(1)))
                .isInstanceOf(TipsyException.class);
    }

    @Test
    void viewIsolation_hidesSecretThresholdUntilOverflowed() {
        GameContext c = ctx();
        var start = game.onStart(c, players(2), t0);

        var pView = (GreedyCupGame.PlayerView) game.buildPlayerView(start.state(), "p1");
        var sView = (GreedyCupGame.ScreenView) game.buildScreenView(start.state());

        assertThat(pView.revealedThreshold()).isNull();
        assertThat(sView.revealedThreshold()).isNull();

        String first = start.state().currentTurnPlayerId();
        var over = game.onAction(start.state(), c,
                new PlayerAction(first, "POUR", Map.of("holdMs", 5000L)), t0.plusSeconds(5));

        var pViewAfter = (GreedyCupGame.PlayerView) game.buildPlayerView(over.state(), "p1");
        var sViewAfter = (GreedyCupGame.ScreenView) game.buildScreenView(over.state());
        assertThat(pViewAfter.revealedThreshold()).isEqualTo(start.state().secretThreshold());
        assertThat(sViewAfter.revealedThreshold()).isEqualTo(start.state().secretThreshold());
    }
}
