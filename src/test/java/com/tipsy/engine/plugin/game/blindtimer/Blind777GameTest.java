package com.tipsy.engine.plugin.game.blindtimer;

import com.tipsy.engine.common.TipsyException;
import com.tipsy.engine.spi.GameContext;
import com.tipsy.engine.spi.GameStepResult;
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

class Blind777GameTest {

    private final Blind777Game game = new Blind777Game();
    private final Instant t0 = Instant.parse("2026-12-10T12:00:00Z");

    private GameContext ctx() {
        return new GameContext("8866", 1, Map.of(), new Random(42));
    }

    private List<PlayerRef> players(int n) {
        List<PlayerRef> list = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            list.add(new PlayerRef("p" + i, "玩家" + i, i, true));
        }
        return list;
    }

    @Test
    void normalCompletion_penalizesFurthestFrom7770AndTriggersGodlikeBonus() {
        var start = game.onStart(ctx(), players(3), t0);
        var s1 = game.onAction(start.state(), ctx(),
                new PlayerAction("p1", "SUBMIT_TIME", Map.of("elapsedMs", 7750L)), t0.plusSeconds(8));
        assertThat(s1.finished()).isFalse();

        var s2 = game.onAction(s1.state(), ctx(),
                new PlayerAction("p2", "SUBMIT_TIME", Map.of("elapsedMs", 8100L)), t0.plusSeconds(9));
        assertThat(s2.finished()).isFalse();

        var s3 = game.onAction(s2.state(), ctx(),
                new PlayerAction("p3", "SUBMIT_TIME", Map.of("elapsedMs", 6200L)), t0.plusSeconds(9));
        assertThat(s3.finished()).isTrue();
        assertThat(s3.penalties()).hasSize(1);
        assertThat(s3.penalties().getFirst().targetPlayerId()).isEqualTo("p3");
        // p1 hit within 20ms (<= 50ms godlike), so penalty escalates to 1.5 cups
        assertThat(s3.penalties().getFirst().baseUnits()).isEqualTo(1.5);
    }

    @Test
    void playerCountBoundaries_min2AndMax12Supported() {
        var minStart = game.onStart(ctx(), players(2), t0);
        assertThat(minStart.state().activePlayers()).hasSize(2);

        var maxStart = game.onStart(ctx(), players(12), t0);
        assertThat(maxStart.state().activePlayers()).hasSize(12);
    }

    @Test
    void playerLeftMidRound_autoSettlesWhenRemainingAllSubmitted() {
        var start = game.onStart(ctx(), players(3), t0);
        var s1 = game.onAction(start.state(), ctx(),
                new PlayerAction("p1", "SUBMIT_TIME", Map.of("elapsedMs", 7700L)), t0.plusSeconds(8));
        var s2 = game.onAction(s1.state(), ctx(),
                new PlayerAction("p2", "SUBMIT_TIME", Map.of("elapsedMs", 9000L)), t0.plusSeconds(9));

        // p3 disconnects and leaves -> p1 & p2 already submitted, should finish immediately without deadlock
        GameStepResult<Blind777Game.State> afterLeft = game.onPlayerLeft(s2.state(), ctx(), "p3", t0.plusSeconds(10));
        assertThat(afterLeft.finished()).isTrue();
        assertThat(afterLeft.penalties()).hasSize(1);
        assertThat(afterLeft.penalties().getFirst().targetPlayerId()).isEqualTo("p2");
    }

    @Test
    void duplicateAndIllegalActions_areRejectedWithoutMutatingState() {
        var start = game.onStart(ctx(), players(2), t0);
        assertThatThrownBy(() -> game.onAction(start.state(), ctx(),
                new PlayerAction("p1", "SUBMIT_TIME", Map.of("elapsedMs", 20L)), t0.plusSeconds(1)))
                .isInstanceOf(TipsyException.class);

        var s1 = game.onAction(start.state(), ctx(),
                new PlayerAction("p1", "SUBMIT_TIME", Map.of("elapsedMs", 7600L)), t0.plusSeconds(8));
        assertThatThrownBy(() -> game.onAction(s1.state(), ctx(),
                new PlayerAction("p1", "SUBMIT_TIME", Map.of("elapsedMs", 7770L)), t0.plusSeconds(8)))
                .isInstanceOf(TipsyException.class);
    }

    @Test
    void viewIsolation_hidesOtherPlayersMillisecondsUntilFinished() {
        var start = game.onStart(ctx(), players(2), t0);
        var s1 = game.onAction(start.state(), ctx(),
                new PlayerAction("p1", "SUBMIT_TIME", Map.of("elapsedMs", 7654L)), t0.plusSeconds(8));

        var p1View = (Blind777Game.PlayerView) game.buildPlayerView(s1.state(), "p1");
        var p2View = (Blind777Game.PlayerView) game.buildPlayerView(s1.state(), "p2");
        var screenView = (Blind777Game.ScreenView) game.buildScreenView(s1.state());

        assertThat(p1View.myElapsedMs()).isEqualTo(7654L);
        assertThat(p2View.myElapsedMs()).isNull();
        assertThat(p2View.rankings()).isEmpty();
        assertThat(screenView.rankings()).isEmpty();
    }
}
