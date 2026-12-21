package com.tipsy.engine.plugin.game.numberclash;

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

class NumberClashGameTest {

    private final NumberClashGame game = new NumberClashGame();
    private final Instant t0 = Instant.parse("2026-12-21T16:00:00Z");

    private GameContext ctx() {
        return new GameContext("9901", 1, Map.of(), new Random(2026));
    }

    private List<PlayerRef> players(int n) {
        List<PlayerRef> list = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            list.add(new PlayerRef("p" + i, "玩家" + i, i, true));
        }
        return list;
    }

    @Test
    void normalCompletion_clashPenalizesClashedPlayersAndZeroClashPenalizesSmallestNumber() {
        GameContext c = ctx();
        // 场景 A：p1 和 p2 同时选 3 撞号，p3 选 4 安全 -> p1、p2 受罚
        var s0 = game.onStart(c, players(3), t0);
        var s1 = game.onAction(s0.state(), c, new PlayerAction("p1", "PICK_NUMBER", Map.of("number", 3)), t0.plusSeconds(1));
        var s2 = game.onAction(s1.state(), c, new PlayerAction("p2", "PICK_NUMBER", Map.of("number", 3)), t0.plusSeconds(2));
        var s3 = game.onAction(s2.state(), c, new PlayerAction("p3", "PICK_NUMBER", Map.of("number", 4)), t0.plusSeconds(3));

        assertThat(s3.finished()).isTrue();
        assertThat(s3.penalties()).extracting(p -> p.targetPlayerId()).containsExactlyInAnyOrder("p1", "p2");
        assertThat(s3.state().noClashRound()).isFalse();

        // 场景 B：全员零撞号（p1=4, p2=1, p3=3）-> 选最小数字 1 的 p2 最怂独饮
        var b0 = game.onStart(c, players(3), t0);
        var b1 = game.onAction(b0.state(), c, new PlayerAction("p1", "PICK_NUMBER", Map.of("number", 4)), t0.plusSeconds(1));
        var b2 = game.onAction(b1.state(), c, new PlayerAction("p2", "PICK_NUMBER", Map.of("number", 1)), t0.plusSeconds(2));
        var b3 = game.onAction(b2.state(), c, new PlayerAction("p3", "PICK_NUMBER", Map.of("number", 3)), t0.plusSeconds(3));

        assertThat(b3.finished()).isTrue();
        assertThat(b3.state().noClashRound()).isTrue();
        assertThat(b3.penalties()).hasSize(1);
        assertThat(b3.penalties().getFirst().targetPlayerId()).isEqualTo("p2");
        assertThat(b3.penalties().getFirst().reason()).contains("最怂");
    }

    @Test
    void playerCountBoundaries_min3AndMax12ScaleNumberRangeProperly() {
        var min3 = game.onStart(ctx(), players(3), t0);
        var max12 = game.onStart(ctx(), players(12), t0);

        assertThat(min3.state().maxNumber()).isEqualTo(4);
        assertThat(max12.state().maxNumber()).isEqualTo(9);
        assertThat(max12.state().activePlayers()).hasSize(12);
    }

    @Test
    void playerLeftAndAway_neverDeadlocksRoundSettlement() {
        GameContext c = ctx();
        var s0 = game.onStart(c, players(3), t0);
        var s1 = game.onAction(s0.state(), c, new PlayerAction("p1", "PICK_NUMBER", Map.of("number", 2)), t0.plusSeconds(1));
        var s2 = game.onAction(s1.state(), c, new PlayerAction("p2", "PICK_NUMBER", Map.of("number", 2)), t0.plusSeconds(2));

        // p3 切后台暂离 -> 前台在线玩家均已选号，立即结算且不误罚 p3 超时
        var settledByAway = game.onPlayerPresenceChanged(s2.state(), c, "p3", false, t0.plusSeconds(3));
        assertThat(settledByAway.finished()).isTrue();
        assertThat(settledByAway.penalties()).extracting(p -> p.targetPlayerId()).containsExactlyInAnyOrder("p1", "p2");

        // p3 直接离场也能正常结算
        var settledByLeft = game.onPlayerLeft(s2.state(), c, "p3", t0.plusSeconds(3));
        assertThat(settledByLeft.finished()).isTrue();
        assertThat(settledByLeft.penalties()).extracting(p -> p.targetPlayerId()).containsExactlyInAnyOrder("p1", "p2");
    }

    @Test
    void illegalMoves_outOfRangeDuplicatePickAndSpectatorRejected() {
        GameContext c = ctx();
        var s0 = game.onStart(c, players(3), t0);

        assertThatThrownBy(() -> game.onAction(s0.state(), c,
                new PlayerAction("p1", "PICK_NUMBER", Map.of("number", 0)), t0.plusSeconds(1)))
                .isInstanceOf(TipsyException.class);
        assertThatThrownBy(() -> game.onAction(s0.state(), c,
                new PlayerAction("p1", "PICK_NUMBER", Map.of("number", 99)), t0.plusSeconds(1)))
                .isInstanceOf(TipsyException.class);
        assertThatThrownBy(() -> game.onAction(s0.state(), c,
                new PlayerAction("p9", "PICK_NUMBER", Map.of("number", 2)), t0.plusSeconds(1)))
                .isInstanceOf(TipsyException.class);

        var s1 = game.onAction(s0.state(), c, new PlayerAction("p1", "PICK_NUMBER", Map.of("number", 2)), t0.plusSeconds(1));
        assertThatThrownBy(() -> game.onAction(s1.state(), c,
                new PlayerAction("p1", "PICK_NUMBER", Map.of("number", 3)), t0.plusSeconds(2)))
                .isInstanceOf(TipsyException.class);
    }

    @Test
    void viewIsolation_hidesOtherPlayersPicksUntilFinished() {
        GameContext c = ctx();
        var s0 = game.onStart(c, players(3), t0);
        var s1 = game.onAction(s0.state(), c, new PlayerAction("p1", "PICK_NUMBER", Map.of("number", 3)), t0.plusSeconds(1));

        var p1View = (NumberClashGame.PlayerView) game.buildPlayerView(s1.state(), "p1");
        var p2View = (NumberClashGame.PlayerView) game.buildPlayerView(s1.state(), "p2");
        var screenView = (NumberClashGame.ScreenView) game.buildScreenView(s1.state());

        assertThat(p1View.myPickedNumber()).isEqualTo(3);
        assertThat(p2View.myPickedNumber()).isNull();
        assertThat(p1View.groups()).isEmpty();
        assertThat(p2View.groups()).isEmpty();
        assertThat(screenView.groups()).isEmpty();
    }
}
