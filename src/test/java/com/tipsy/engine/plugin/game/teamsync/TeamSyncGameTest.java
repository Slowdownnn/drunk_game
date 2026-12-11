package com.tipsy.engine.plugin.game.teamsync;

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

class TeamSyncGameTest {

    private final TeamSyncGame game = new TeamSyncGame();
    private final Instant t0 = Instant.parse("2026-12-10T12:00:00Z");

    private GameContext ctx() {
        return new GameContext("8866", 1, Map.of(), new Random(88));
    }

    private List<PlayerRef> players(int n) {
        List<PlayerRef> list = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            list.add(new PlayerRef("p" + i, "玩家" + i, i, true));
        }
        return list;
    }

    @Test
    void normalCompletion_losingSplitTeamDrinksWhilePerfectTeamEscapes() {
        GameContext c = ctx();
        var start = game.onStart(c, players(4), t0);
        TeamSyncGame.State st = start.state();

        List<String> redIds = st.teams().entrySet().stream()
                .filter(e -> e.getValue() == TeamSyncGame.Team.RED).map(Map.Entry::getKey).toList();
        List<String> blueIds = st.teams().entrySet().stream()
                .filter(e -> e.getValue() == TeamSyncGame.Team.BLUE).map(Map.Entry::getKey).toList();

        // Red team all pick A (100% sync); Blue team splits A vs B (50% sync -> Blue drinks!)
        for (String rid : redIds) {
            st = game.onAction(st, c, new PlayerAction(rid, "CHOOSE_OPTION", Map.of("choice", "A")), t0.plusSeconds(2)).state();
        }
        var b1 = game.onAction(st, c, new PlayerAction(blueIds.get(0), "CHOOSE_OPTION", Map.of("choice", "A")), t0.plusSeconds(3));
        var fin = game.onAction(b1.state(), c, new PlayerAction(blueIds.get(1), "CHOOSE_OPTION", Map.of("choice", "B")), t0.plusSeconds(4));

        assertThat(fin.finished()).isTrue();
        assertThat(fin.penalties()).extracting("targetPlayerId")
                .containsExactlyInAnyOrderElementsOf(blueIds);
    }

    @Test
    void playerCountBoundaries_min4AndMax12Supported() {
        var min4 = game.onStart(ctx(), players(4), t0).state();
        assertThat(min4.teams()).hasSize(4);
        assertThat(min4.teams().values().stream().filter(t -> t == TeamSyncGame.Team.RED).count()).isEqualTo(2);

        var max12 = game.onStart(ctx(), players(12), t0).state();
        assertThat(max12.teams()).hasSize(12);
    }

    @Test
    void playerLeftMidRound_finishesWhenRemainingAllChose() {
        GameContext c = ctx();
        var start = game.onStart(c, players(4), t0);
        TeamSyncGame.State st = start.state();
        for (int i = 1; i <= 3; i++) {
            st = game.onAction(st, c, new PlayerAction("p" + i, "CHOOSE_OPTION", Map.of("choice", "A")), t0.plusSeconds(i)).state();
        }
        var afterLeft = game.onPlayerLeft(st, c, "p4", t0.plusSeconds(5));
        assertThat(afterLeft.finished()).isTrue();
    }

    @Test
    void duplicateAndInvalidChoices_areRejected() {
        GameContext c = ctx();
        var start = game.onStart(c, players(4), t0);
        assertThatThrownBy(() -> game.onAction(start.state(), c,
                new PlayerAction("p1", "CHOOSE_OPTION", Map.of("choice", "C")), t0.plusSeconds(1)))
                .isInstanceOf(TipsyException.class);

        var s1 = game.onAction(start.state(), c,
                new PlayerAction("p1", "CHOOSE_OPTION", Map.of("choice", "A")), t0.plusSeconds(1));
        assertThatThrownBy(() -> game.onAction(s1.state(), c,
                new PlayerAction("p1", "CHOOSE_OPTION", Map.of("choice", "B")), t0.plusSeconds(2)))
                .isInstanceOf(TipsyException.class);
    }

    @Test
    void viewIsolation_hidesTeammatesChoicesUntilFinished() {
        GameContext c = ctx();
        var start = game.onStart(c, players(4), t0);
        var s1 = game.onAction(start.state(), c,
                new PlayerAction("p1", "CHOOSE_OPTION", Map.of("choice", "A")), t0.plusSeconds(1));

        var p2View = (TeamSyncGame.PlayerView) game.buildPlayerView(s1.state(), "p2");
        var screenView = (TeamSyncGame.ScreenView) game.buildScreenView(s1.state());

        assertThat(p2View.reveal()).isNull();
        assertThat(screenView.reveal()).isNull();
        assertThat(p2View.redTeam()).allMatch(m -> m.revealedChoice() == null);
        assertThat(p2View.blueTeam()).allMatch(m -> m.revealedChoice() == null);
    }
}
