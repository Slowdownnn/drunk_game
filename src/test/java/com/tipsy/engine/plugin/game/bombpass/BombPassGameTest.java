package com.tipsy.engine.plugin.game.bombpass;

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

class BombPassGameTest {

    private final BombPassGame game = new BombPassGame();
    private final Instant t0 = Instant.parse("2026-12-10T12:00:00Z");

    private GameContext ctx() {
        return new GameContext("8866", 1, Map.of(), new Random(7));
    }

    private List<PlayerRef> players(int n) {
        List<PlayerRef> list = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            list.add(new PlayerRef("p" + i, "玩家" + i, i, true));
        }
        return list;
    }

    @Test
    void normalCompletion_passesBombAndExplodesOnHolderWhenFuseExpires() {
        GameContext c = ctx();
        var start = game.onStart(c, players(3), t0);
        String firstHolder = start.state().holderPlayerId();

        var afterPass = game.onAction(start.state(), c,
                new PlayerAction(firstHolder, "PASS_BOMB", Map.of()), t0.plusSeconds(1));
        assertThat(afterPass.finished()).isFalse();
        assertThat(afterPass.state().holderPlayerId()).isNotEqualTo(firstHolder);
        assertThat(afterPass.state().passCount()).isEqualTo(1);

        String victim = afterPass.state().holderPlayerId();
        Instant afterExplosion = Instant.ofEpochMilli(afterPass.state().explodeAtMs() + 10);
        var boom = game.onTick(afterPass.state(), c, afterExplosion);

        assertThat(boom.finished()).isTrue();
        assertThat(boom.penalties()).hasSize(1);
        assertThat(boom.penalties().getFirst().targetPlayerId()).isEqualTo(victim);
        assertThat(boom.penalties().getFirst().baseUnits()).isEqualTo(1.0);
    }

    @Test
    void playerCountBoundaries_min2AndMax12Supported() {
        assertThat(game.onStart(ctx(), players(2), t0).state().activePlayers()).hasSize(2);
        assertThat(game.onStart(ctx(), players(12), t0).state().activePlayers()).hasSize(12);
    }

    @Test
    void playerLeftMidRound_holderDisconnectTransfersBombImmediately() {
        GameContext c = ctx();
        var start = game.onStart(c, players(3), t0);
        String holder = start.state().holderPlayerId();

        var res = game.onPlayerLeft(start.state(), c, holder, t0.plusSeconds(2));
        assertThat(res.finished()).isFalse();
        assertThat(res.state().holderPlayerId()).isNotEqualTo(holder);
        assertThat(res.state().activePlayers()).doesNotContainKey(holder);
    }

    @Test
    void illegalAndCooldownActions_areRejected() {
        GameContext c = ctx();
        var start = game.onStart(c, players(3), t0);
        String holder = start.state().holderPlayerId();
        String nonHolder = start.state().activePlayers().keySet().stream()
                .filter(id -> !id.equals(holder)).findFirst().orElseThrow();

        // Non-holder cannot pass
        assertThatThrownBy(() -> game.onAction(start.state(), c,
                new PlayerAction(nonHolder, "PASS_BOMB", Map.of()), t0.plusSeconds(1)))
                .isInstanceOf(TipsyException.class);

        // Immediate pass within 600ms cooldown is rejected
        assertThatThrownBy(() -> game.onAction(start.state(), c,
                new PlayerAction(holder, "PASS_BOMB", Map.of()), t0.plusMillis(100)))
                .isInstanceOf(TipsyException.class);
    }

    @Test
    void viewIsolation_neverExposesExplodeTimestampToClientOrDisplay() {
        var start = game.onStart(ctx(), players(3), t0);
        Object pView = game.buildPlayerView(start.state(), "p1");
        Object sView = game.buildScreenView(start.state());

        List<String> playerFields = Arrays.stream(pView.getClass().getRecordComponents())
                .map(RecordComponent::getName).toList();
        List<String> screenFields = Arrays.stream(sView.getClass().getRecordComponents())
                .map(RecordComponent::getName).toList();

        assertThat(playerFields).doesNotContain("explodeAtMs");
        assertThat(screenFields).doesNotContain("explodeAtMs");
    }
}
