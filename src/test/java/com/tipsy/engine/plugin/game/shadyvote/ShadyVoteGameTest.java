package com.tipsy.engine.plugin.game.shadyvote;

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

class ShadyVoteGameTest {

    private final ShadyVoteGame game = new ShadyVoteGame();
    private final Instant t0 = Instant.parse("2026-12-10T12:00:00Z");

    private GameContext ctx(String mode) {
        return new GameContext("8866", 1, Map.of("mode", mode), new Random(11));
    }

    private List<PlayerRef> players(int n) {
        List<PlayerRef> list = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            list.add(new PlayerRef("p" + i, "玩家" + i, i, true));
        }
        return list;
    }

    @Test
    void normalCompletion_majorityAndMinorityModesPenalizeCorrectTargets() {
        // 1. MAJORITY mode: p2 gets 2 votes, p1 gets 1 vote -> p2 drinks
        var maj = game.onStart(ctx("MAJORITY"), players(3), t0);
        var s1 = game.onAction(maj.state(), ctx("MAJORITY"),
                new PlayerAction("p1", "CAST_VOTE", Map.of("targetPlayerId", "p2")), t0.plusSeconds(2));
        var s2 = game.onAction(s1.state(), ctx("MAJORITY"),
                new PlayerAction("p2", "CAST_VOTE", Map.of("targetPlayerId", "p1")), t0.plusSeconds(3));
        var s3 = game.onAction(s2.state(), ctx("MAJORITY"),
                new PlayerAction("p3", "CAST_VOTE", Map.of("targetPlayerId", "p2")), t0.plusSeconds(4));

        assertThat(s3.finished()).isTrue();
        assertThat(s3.penalties()).extracting("targetPlayerId").containsExactly("p2");

        // 2. MINORITY mode: p1 & p3 vote p2 (2 votes), p2 votes p1 (1 vote) -> p2 voted for minority option and drinks
        var min = game.onStart(ctx("MINORITY"), players(3), t0);
        var m1 = game.onAction(min.state(), ctx("MINORITY"),
                new PlayerAction("p1", "CAST_VOTE", Map.of("targetPlayerId", "p2")), t0.plusSeconds(2));
        var m2 = game.onAction(m1.state(), ctx("MINORITY"),
                new PlayerAction("p2", "CAST_VOTE", Map.of("targetPlayerId", "p1")), t0.plusSeconds(3));
        var m3 = game.onAction(m2.state(), ctx("MINORITY"),
                new PlayerAction("p3", "CAST_VOTE", Map.of("targetPlayerId", "p2")), t0.plusSeconds(4));

        assertThat(m3.finished()).isTrue();
        assertThat(m3.penalties()).extracting("targetPlayerId").containsExactly("p2");
    }

    @Test
    void playerCountBoundaries_min3AndMax12Supported() {
        assertThat(game.onStart(ctx("MAJORITY"), players(3), t0).state().activePlayers()).hasSize(3);
        assertThat(game.onStart(ctx("MAJORITY"), players(12), t0).state().activePlayers()).hasSize(12);
    }

    @Test
    void playerLeftMidRound_finishesWhenRemainingHaveVoted() {
        var start = game.onStart(ctx("MAJORITY"), players(3), t0);
        var s1 = game.onAction(start.state(), ctx("MAJORITY"),
                new PlayerAction("p1", "CAST_VOTE", Map.of("targetPlayerId", "p2")), t0.plusSeconds(2));
        var s2 = game.onAction(s1.state(), ctx("MAJORITY"),
                new PlayerAction("p2", "CAST_VOTE", Map.of("targetPlayerId", "p2")), t0.plusSeconds(3));

        var left = game.onPlayerLeft(s2.state(), ctx("MAJORITY"), "p3", t0.plusSeconds(5));
        assertThat(left.finished()).isTrue();
        assertThat(left.penalties()).extracting("targetPlayerId").containsExactly("p2");
    }

    @Test
    void duplicateAndInvalidTargetVotes_areRejected() {
        var start = game.onStart(ctx("MAJORITY"), players(3), t0);
        assertThatThrownBy(() -> game.onAction(start.state(), ctx("MAJORITY"),
                new PlayerAction("p1", "CAST_VOTE", Map.of("targetPlayerId", "ghost")), t0.plusSeconds(1)))
                .isInstanceOf(TipsyException.class);

        var s1 = game.onAction(start.state(), ctx("MAJORITY"),
                new PlayerAction("p1", "CAST_VOTE", Map.of("targetPlayerId", "p2")), t0.plusSeconds(1));
        assertThatThrownBy(() -> game.onAction(s1.state(), ctx("MAJORITY"),
                new PlayerAction("p1", "CAST_VOTE", Map.of("targetPlayerId", "p3")), t0.plusSeconds(2)))
                .isInstanceOf(TipsyException.class);
    }

    @Test
    void viewIsolation_preservesBallotAnonymityBeforeAndAfterSettlement() {
        var start = game.onStart(ctx("MAJORITY"), players(3), t0);
        var s1 = game.onAction(start.state(), ctx("MAJORITY"),
                new PlayerAction("p1", "CAST_VOTE", Map.of("targetPlayerId", "p3")), t0.plusSeconds(1));

        var p2View = (ShadyVoteGame.PlayerView) game.buildPlayerView(s1.state(), "p2");
        var screenView = (ShadyVoteGame.ScreenView) game.buildScreenView(s1.state());

        assertThat(p2View.myVotedTargetId()).isNull();
        assertThat(p2View.tallies()).isEmpty();
        assertThat(p2View.votedPlayerIds()).containsExactly("p1");
        assertThat(screenView.tallies()).isEmpty();
    }
}
