package com.tipsy.engine.plugin.game.reactionlight;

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

class ReactionLightGameTest {

    private final ReactionLightGame game = new ReactionLightGame();
    private final Instant t0 = Instant.parse("2026-12-10T12:00:00Z");

    private GameContext ctx() {
        return new GameContext("8866", 1, Map.of(), new Random(123));
    }

    private List<PlayerRef> players(int n) {
        List<PlayerRef> list = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            list.add(new PlayerRef("p" + i, "玩家" + i, i, true));
        }
        return list;
    }

    @Test
    void normalCompletion_falseStarterAndSlowestOnGreenArePenalized() {
        GameContext c = ctx();
        var start = game.onStart(c, players(3), t0);
        long greenMs = start.state().greenAtMs();

        // p1 taps too early -> false start!
        var s1 = game.onAction(start.state(), c,
                new PlayerAction("p1", "TAP", Map.of()), Instant.ofEpochMilli(greenMs - 500));
        assertThat(s1.finished()).isFalse();
        assertThat(s1.state().falseStartIds()).containsExactly("p1");

        // Tick transitions signal to GREEN_GO
        var greenTick = game.onTick(s1.state(), c, Instant.ofEpochMilli(greenMs + 10));
        assertThat(greenTick.state().signal()).isEqualTo(ReactionLightGame.Signal.GREEN_GO);

        // p2 taps fast (180ms), p3 taps slow (490ms)
        var s2 = game.onAction(greenTick.state(), c,
                new PlayerAction("p2", "TAP", Map.of("reactionMs", 180L)), Instant.ofEpochMilli(greenMs + 190));
        var s3 = game.onAction(s2.state(), c,
                new PlayerAction("p3", "TAP", Map.of("reactionMs", 490L)), Instant.ofEpochMilli(greenMs + 500));

        assertThat(s3.finished()).isTrue();
        assertThat(s3.penalties()).extracting("targetPlayerId").containsExactlyInAnyOrder("p1", "p3");
    }

    @Test
    void playerCountBoundaries_min2AndMax12Supported() {
        assertThat(game.onStart(ctx(), players(2), t0).state().activePlayers()).hasSize(2);
        assertThat(game.onStart(ctx(), players(12), t0).state().activePlayers()).hasSize(12);
    }

    @Test
    void playerLeftMidRound_finishesWhenRemainingHaveCompleted() {
        GameContext c = ctx();
        var start = game.onStart(c, players(3), t0);
        long greenMs = start.state().greenAtMs();

        var s1 = game.onAction(start.state(), c,
                new PlayerAction("p1", "TAP", Map.of("reactionMs", 200L)), Instant.ofEpochMilli(greenMs + 200));
        var s2 = game.onAction(s1.state(), c,
                new PlayerAction("p2", "TAP", Map.of("reactionMs", 350L)), Instant.ofEpochMilli(greenMs + 350));

        var afterLeft = game.onPlayerLeft(s2.state(), c, "p3", Instant.ofEpochMilli(greenMs + 400));
        assertThat(afterLeft.finished()).isTrue();
        assertThat(afterLeft.penalties()).extracting("targetPlayerId").containsExactly("p2");
    }

    @Test
    void duplicateAndUnknownActions_areRejected() {
        GameContext c = ctx();
        var start = game.onStart(c, players(2), t0);

        assertThatThrownBy(() -> game.onAction(start.state(), c,
                new PlayerAction("p1", "HOLD", Map.of()), t0.plusMillis(100)))
                .isInstanceOf(TipsyException.class);

        var s1 = game.onAction(start.state(), c,
                new PlayerAction("p1", "TAP", Map.of()), t0.plusMillis(100));
        assertThatThrownBy(() -> game.onAction(s1.state(), c,
                new PlayerAction("p1", "TAP", Map.of()), t0.plusMillis(200)))
                .isInstanceOf(TipsyException.class);
    }

    @Test
    void viewIsolation_neverExposesGreenOrFakeTimestampsToClients() {
        var start = game.onStart(ctx(), players(2), t0);
        Object pView = game.buildPlayerView(start.state(), "p1");
        Object sView = game.buildScreenView(start.state());

        List<String> pFields = Arrays.stream(pView.getClass().getRecordComponents())
                .map(RecordComponent::getName).toList();
        List<String> sFields = Arrays.stream(sView.getClass().getRecordComponents())
                .map(RecordComponent::getName).toList();

        assertThat(pFields).doesNotContain("greenAtMs", "fakeStartMs", "fakeEndMs");
        assertThat(sFields).doesNotContain("greenAtMs", "fakeStartMs", "fakeEndMs");
    }
}
