package com.tipsy.engine.plugin.game.silentactor;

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

class SilentActorGameTest {

    private final SilentActorGame game = new SilentActorGame();
    private final Instant t0 = Instant.parse("2026-12-21T16:10:00Z");

    private GameContext ctx() {
        return new GameContext("9902", 1, Map.of(), new Random(2026));
    }

    private List<PlayerRef> players(int n) {
        List<PlayerRef> list = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            list.add(new PlayerRef("p" + i, "玩家" + i, i, true));
        }
        return list;
    }

    @Test
    void normalCompletion_caughtActorDrinks1_5AndEscapedActorPenalizesWrongDetectives() {
        GameContext c = ctx();
        var s0 = game.onStart(c, players(4), t0);
        String actor = s0.state().actorPlayerId();
        List<String> detectives = s0.state().activePlayers().keySet().stream()
                .filter(id -> !id.equals(actor))
                .toList();
        String decoyTarget = detectives.getFirst();

        // 18 秒观察期结束后进入 VOTING
        var voting = game.onTick(s0.state(), c, t0.plusSeconds(SilentActorGame.OBSERVE_SECONDS));
        assertThat(voting.state().phase()).isEqualTo(SilentActorGame.Phase.VOTING);

        // 场景 A：3 名侦探中有 2 人抓住影帝 -> 影帝落网独喝 1.5 杯
        var v1 = game.onAction(voting.state(), c, new PlayerAction(detectives.get(0), "CAST_VOTE", Map.of("targetPlayerId", actor)), t0.plusSeconds(20));
        var v2 = game.onAction(v1.state(), c, new PlayerAction(detectives.get(1), "CAST_VOTE", Map.of("targetPlayerId", actor)), t0.plusSeconds(21));
        var v3 = game.onAction(v2.state(), c, new PlayerAction(detectives.get(2), "CAST_VOTE", Map.of("targetPlayerId", decoyTarget)), t0.plusSeconds(22));
        var v4 = game.onAction(v3.state(), c, new PlayerAction(actor, "CAST_VOTE", Map.of("targetPlayerId", decoyTarget)), t0.plusSeconds(23));

        assertThat(v4.finished()).isTrue();
        assertThat(v4.state().actorCaught()).isTrue();
        assertThat(v4.penalties()).hasSize(1);
        assertThat(v4.penalties().getFirst().targetPlayerId()).isEqualTo(actor);
        assertThat(v4.penalties().getFirst().baseUnits()).isEqualTo(1.5);

        // 场景 B：2 名侦探看走眼投给了 decoyTarget，1 名侦探投中 actor -> 影帝脱身，2 名看走眼的侦探各喝 0.5 杯
        var e1 = game.onAction(voting.state(), c, new PlayerAction(detectives.get(0), "CAST_VOTE", Map.of("targetPlayerId", actor)), t0.plusSeconds(20));
        var e2 = game.onAction(e1.state(), c, new PlayerAction(detectives.get(1), "CAST_VOTE", Map.of("targetPlayerId", decoyTarget)), t0.plusSeconds(21));
        var e3 = game.onAction(e2.state(), c, new PlayerAction(detectives.get(2), "CAST_VOTE", Map.of("targetPlayerId", decoyTarget)), t0.plusSeconds(22));
        var e4 = game.onAction(e3.state(), c, new PlayerAction(actor, "CAST_VOTE", Map.of("targetPlayerId", decoyTarget)), t0.plusSeconds(23));

        assertThat(e4.finished()).isTrue();
        assertThat(e4.state().actorCaught()).isFalse();
        assertThat(e4.penalties()).extracting(p -> p.targetPlayerId())
                .containsExactlyInAnyOrder(detectives.get(1), detectives.get(2));
        assertThat(e4.penalties()).allMatch(p -> p.baseUnits() == 0.5);

        // 场景 C：4人局（3名侦探）中仅 1 名侦探投了影帝、其余人超时未投 -> 不足 2 票不算抓包成功
        var singleVote = game.onAction(voting.state(), c,
                new PlayerAction(detectives.get(0), "CAST_VOTE", Map.of("targetPlayerId", actor)), t0.plusSeconds(26));
        var timedOut = game.onTick(singleVote.state(), c, t0.plusSeconds(SilentActorGame.OBSERVE_SECONDS + SilentActorGame.VOTE_SECONDS + 1));
        assertThat(timedOut.finished()).isTrue();
        assertThat(timedOut.state().actorCaught()).isFalse();

        // 房主在观察期可一键提前推进进入指认期
        assertThat(game.supportsAdvancePhase(s0.state())).isTrue();
        var advanced = game.onHostAdvancePhase(s0.state(), c, t0.plusSeconds(8));
        assertThat(advanced.state().phase()).isEqualTo(SilentActorGame.Phase.VOTING);
        assertThat(game.supportsAdvancePhase(advanced.state())).isFalse();
    }

    @Test
    void playerCountBoundaries_min3AndMax12Supported() {
        assertThat(game.onStart(ctx(), players(3), t0).state().activePlayers()).hasSize(3);
        assertThat(game.onStart(ctx(), players(12), t0).state().activePlayers()).hasSize(12);
    }

    @Test
    void playerLeft_actorLeavingCancelsCleanlyAndDetectiveLeavingDoesNotDeadlock() {
        GameContext c = ctx();
        var s0 = game.onStart(c, players(3), t0);
        String actor = s0.state().actorPlayerId();
        String det = s0.state().activePlayers().keySet().stream().filter(id -> !id.equals(actor)).findFirst().orElseThrow();

        var actorLeft = game.onPlayerLeft(s0.state(), c, actor, t0.plusSeconds(5));
        assertThat(actorLeft.finished()).isTrue();
        assertThat(actorLeft.penalties()).isEmpty();

        var detLeft = game.onPlayerLeft(s0.state(), c, det, t0.plusSeconds(5));
        assertThat(detLeft.finished()).isFalse();
        assertThat(detLeft.state().activePlayers()).hasSize(2);
    }

    @Test
    void illegalMoves_votingDuringObserveSelfVoteAndRerollWorkProperly() {
        GameContext c = ctx();
        var s0 = game.onStart(c, players(3), t0);
        String p1 = "p1";

        // 观察期禁止投票
        assertThatThrownBy(() -> game.onAction(s0.state(), c,
                new PlayerAction(p1, "CAST_VOTE", Map.of("targetPlayerId", "p2")), t0.plusSeconds(2)))
                .isInstanceOf(TipsyException.class);

        // 房主换一题后保持 OBSERVING 并刷新动作
        var rerolled = game.onHostRerollPrompt(s0.state(), c, t0.plusSeconds(3));
        assertThat(rerolled.state().phase()).isEqualTo(SilentActorGame.Phase.OBSERVING);
        assertThat(rerolled.state().actorAction()).isNotBlank();

        // 投票期禁止投给自己
        var voting = game.onTick(rerolled.state(), c, t0.plusSeconds(3 + SilentActorGame.OBSERVE_SECONDS));
        assertThatThrownBy(() -> game.onAction(voting.state(), c,
                new PlayerAction(p1, "CAST_VOTE", Map.of("targetPlayerId", p1)), t0.plusSeconds(25)))
                .isInstanceOf(TipsyException.class);
    }

    @Test
    void viewIsolation_secretActionOnlyVisibleToActorNeverToDetectivesOrDisplayScreen() {
        GameContext c = ctx();
        var s0 = game.onStart(c, players(4), t0);
        String actor = s0.state().actorPlayerId();
        String detective = s0.state().activePlayers().keySet().stream()
                .filter(id -> !id.equals(actor)).findFirst().orElseThrow();

        var actorView = (SilentActorGame.PlayerView) game.buildPlayerView(s0.state(), actor);
        var detView = (SilentActorGame.PlayerView) game.buildPlayerView(s0.state(), detective);
        var screenView = (SilentActorGame.ScreenView) game.buildScreenView(s0.state());

        assertThat(actorView.isActor()).isTrue();
        assertThat(actorView.secretAction()).isEqualTo(s0.state().actorAction());
        assertThat(actorView.revealedActorId()).isNull();

        assertThat(detView.isActor()).isFalse();
        assertThat(detView.secretAction()).isNull();
        assertThat(detView.revealedActorId()).isNull();
        assertThat(detView.revealedAction()).isNull();

        assertThat(screenView.revealedActorId()).isNull();
        assertThat(screenView.revealedAction()).isNull();
    }
}
