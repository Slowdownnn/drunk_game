package com.tipsy.engine.room;

import com.tipsy.engine.pipeline.PenaltyPipeline;
import com.tipsy.engine.playlist.PlaylistOrchestrator;
import com.tipsy.engine.plugin.game.blindtimer.Blind777Game;
import com.tipsy.engine.plugin.game.bombpass.BombPassGame;
import com.tipsy.engine.plugin.game.greedycup.GreedyCupGame;
import com.tipsy.engine.plugin.game.highlow.HighLowGame;
import com.tipsy.engine.plugin.game.reactionlight.ReactionLightGame;
import com.tipsy.engine.plugin.game.shadyvote.ShadyVoteGame;
import com.tipsy.engine.plugin.game.teamsync.TeamSyncGame;
import com.tipsy.engine.plugin.item.AddFuelCard;
import com.tipsy.engine.plugin.item.DragBuddyCard;
import com.tipsy.engine.plugin.item.ImmunityTokenCard;
import com.tipsy.engine.plugin.item.ReflectShieldCard;
import com.tipsy.engine.plugin.modifier.DoubleCarnivalModifier;
import com.tipsy.engine.plugin.quest.BuiltInSideQuestsConfig;
import com.tipsy.engine.spi.GameContext;
import com.tipsy.engine.spi.PlayerRef;
import com.tipsy.engine.transport.dto.S2CEnvelope;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class AwayPresenceAndAutoSkipIntegrationTest {

    private RoomActor buildRoom(
            RoomActorAndPipelineIntegrationTest.MutableClock clock,
            RoomActorAndPipelineIntegrationTest.InMemoryOutbound outbound
    ) {
        GameRegistry gameRegistry = new GameRegistry(List.of(
                new Blind777Game(),
                new BombPassGame(),
                new GreedyCupGame(),
                new HighLowGame(),
                new ReactionLightGame(),
                new ShadyVoteGame(),
                new TeamSyncGame()
        ));
        BuiltInSideQuestsConfig questsCfg = new BuiltInSideQuestsConfig();
        RoguelikeRegistry roguelikeRegistry = new RoguelikeRegistry(
                List.of(new ReflectShieldCard(), new DragBuddyCard(), new ImmunityTokenCard(), new AddFuelCard()),
                List.of(new DoubleCarnivalModifier()),
                List.of(questsCfg.questReally(), questsCfg.questPraise())
        );
        return new RoomActor(
                "6688",
                clock,
                gameRegistry,
                roguelikeRegistry,
                new PlaylistOrchestrator(),
                new PenaltyPipeline(),
                outbound,
                new Random(2026)
        );
    }

    @Test
    void awayVsOffline_wsAwayFollowedByClosePreservesAwayAndHttpSyncFastResumes() {
        var clock = new RoomActorAndPipelineIntegrationTest.MutableClock(Instant.parse("2026-12-17T12:00:00Z"));
        var outbound = new RoomActorAndPipelineIntegrationTest.InMemoryOutbound();
        RoomActor room = buildRoom(clock, outbound);

        try {
            room.submit(new RoomCommand.JoinCommand("s1", "j1", "房主甲", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s2", "j2", "酒友乙", ClientRole.PLAYER)).join();

            var p2Ack = outbound.findLastPayload("s2", "JOIN_ACK", RoomActor.JoinAckPayload.class);
            long seqBeforeAway = room.currentSnapshotSeq();

            // 模拟前端 visibilitychange -> hidden：先发 AWAY，紧接着 WebSocket 关闭触发 DisconnectCommand
            room.submit(new RoomCommand.AwayCommand("s2", null)).join();
            room.submit(new RoomCommand.DisconnectCommand("s2")).join();

            var p1SnapAfterAway = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            var p2PublicWhileAway = p1SnapAfterAway.players().stream()
                    .filter(p -> p.playerId().equals(p2Ack.playerId()))
                    .findFirst().orElseThrow();
            assertThat(p2PublicWhileAway.presence()).isEqualTo("AWAY");
            // 暂离玩家仍保留座位（不标为掉线踢出）
            assertThat(p2PublicWhileAway.online()).isTrue();
            assertThat(room.currentSnapshotSeq()).isGreaterThan(seqBeforeAway);

            // 模拟切回前台：先走 HTTP /sync 快速拿最新快照，应立即把状态恢复为 ONLINE
            clock.advance(Duration.ofSeconds(15));
            S2CEnvelope syncReply = room.fetchSnapshotForHttp(p2Ack.playerToken(), ClientRole.PLAYER).join();
            var syncedPayload = (RoomActor.StateSnapshotPayload) syncReply.payload();
            var p2PublicAfterSync = syncedPayload.players().stream()
                    .filter(p -> p.playerId().equals(p2Ack.playerId()))
                    .findFirst().orElseThrow();
            assertThat(p2PublicAfterSync.presence()).isEqualTo("ONLINE");

            // 紧随其后的 WebSocket RECONNECT 不应再次触发全房冗余广播推高 seq
            long seqAfterHttpResume = room.currentSnapshotSeq();
            room.submit(new RoomCommand.ReconnectCommand("s2-new", "rec-2", p2Ack.playerToken(), ClientRole.PLAYER)).join();
            assertThat(room.currentSnapshotSeq()).isEqualTo(seqAfterHttpResume);
            var wsRestoredSnap = outbound.findLastPayload("s2-new", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(wsRestoredSnap).isNotNull();
            assertThat(wsRestoredSnap.selfPlayerId()).isEqualTo(p2Ack.playerId());
        } finally {
            room.shutdown();
        }
    }

    @Test
    void phaseGracePeriod_awayHostInLobbyRetainsCrownPast60sUntil5MinGraceExpires() {
        var clock = new RoomActorAndPipelineIntegrationTest.MutableClock(Instant.parse("2026-12-17T12:10:00Z"));
        var outbound = new RoomActorAndPipelineIntegrationTest.InMemoryOutbound();
        RoomActor room = buildRoom(clock, outbound);

        try {
            room.submit(new RoomCommand.JoinCommand("s1", "j1", "房主甲", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s2", "j2", "酒友乙", ClientRole.PLAYER)).join();

            // 房主在大厅切去回微信（AWAY）
            room.submit(new RoomCommand.AwayCommand("s1", null)).join();
            room.submit(new RoomCommand.DisconnectCommand("s1")).join();

            // 经过 180 秒（远超普通掉线的 60s）：大厅 AWAY 宽限期为 5 分钟，房主之位与暂离态完好保留
            clock.advance(Duration.ofSeconds(180));
            room.submit(new RoomCommand.TickCommand()).join();

            var snapAt3Min = outbound.findLastPayload("s2", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            var hostAt3Min = snapAt3Min.players().stream().filter(p -> p.playerId().equals("p1")).findFirst().orElseThrow();
            assertThat(hostAt3Min.presence()).isEqualTo("AWAY");
            assertThat(hostAt3Min.host()).isTrue();

            // 超过 300 秒（5 分钟）仍未归来：自动降级为 OFFLINE 并移交房主给在线玩家 p2
            clock.advance(Duration.ofSeconds(125));
            room.submit(new RoomCommand.TickCommand()).join();

            var snapAt5Min = outbound.findLastPayload("s2", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            var p1AfterExpire = snapAt5Min.players().stream().filter(p -> p.playerId().equals("p1")).findFirst().orElseThrow();
            var p2AfterExpire = snapAt5Min.players().stream().filter(p -> p.playerId().equals("p2")).findFirst().orElseThrow();
            assertThat(p1AfterExpire.presence()).isEqualTo("OFFLINE");
            assertThat(p1AfterExpire.host()).isFalse();
            assertThat(p2AfterExpire.host()).isTrue();
        } finally {
            room.shutdown();
        }
    }

    @Test
    void highLowAndGreedyCup_awayOnActiveTurnWaits20SecondsThenAutoSkipsWithoutExploding() {
        var clock = new RoomActorAndPipelineIntegrationTest.MutableClock(Instant.parse("2026-12-17T12:20:00Z"));
        var outbound = new RoomActorAndPipelineIntegrationTest.InMemoryOutbound();
        RoomActor room = buildRoom(clock, outbound);

        try {
            room.submit(new RoomCommand.JoinCommand("s1", "j1", "甲", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s2", "j2", "乙", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s3", "j3", "丙", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.HostCommand("s1", "cfg", "SET_ROGUELIKE_CONFIG", Map.of("modifiersEnabled", false))).join();

            // 1. 高低牌：轮到操作的人思考 12 秒后切后台（距原 25s 截止只剩 13 秒），应重新获得 20 秒暂离倒计时并在满 20 秒后自动跳过
            room.submit(new RoomCommand.HostCommand("s1", "st-hl", "START_GAME", Map.of("gameId", "high_low"))).join();
            var hlSnap = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            String firstTurnId = ((HighLowGame.PlayerView) hlSnap.gameView()).currentTurnPlayerId();
            String firstSession = "s" + firstTurnId.substring(1);
            String observerSession = firstSession.equals("s1") ? "s2" : "s1";

            clock.advance(Duration.ofSeconds(12));
            room.submit(new RoomCommand.AwayCommand(firstSession, null)).join();
            room.submit(new RoomCommand.DisconnectCommand(firstSession)).join();

            // 切走后 15 秒（累计开局 27 秒，已过原 25s）：不应炸池，仍在等待暂离的 20s 满期
            clock.advance(Duration.ofSeconds(15));
            room.submit(new RoomCommand.TickCommand()).join();
            var midSnap = outbound.findLastPayload(observerSession, "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(midSnap.roomStatus()).isEqualTo("IN_GAME");
            assertThat(((HighLowGame.PlayerView) midSnap.gameView()).currentTurnPlayerId()).isEqualTo(firstTurnId);

            // 切走满 20 秒：自动跳过该暂离玩家，轮转给下一位在线玩家，酒池不爆！
            clock.advance(Duration.ofSeconds(5));
            room.submit(new RoomCommand.TickCommand()).join();
            var skippedSnap = outbound.findLastPayload(observerSession, "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(skippedSnap.roomStatus()).isEqualTo("IN_GAME");
            var hlAfterSkip = (HighLowGame.PlayerView) skippedSnap.gameView();
            assertThat(hlAfterSkip.currentTurnPlayerId()).isNotEqualTo(firstTurnId);
            assertThat(hlAfterSkip.phase()).isEqualTo("PLAYING");

            // 回到大厅切测《贪心倒酒杯》按住倒酒中途切走 -> 取消按压并在 20 秒后自动跳过
            room.submit(new RoomCommand.HostCommand("s1", "back", "BACK_TO_LOBBY", Map.of())).join();
            // 让刚才暂离的玩家重连回来
            var firstToken = switch (firstSession) {
                case "s1" -> outbound.findLastPayload("s1", "JOIN_ACK", RoomActor.JoinAckPayload.class).playerToken();
                case "s2" -> outbound.findLastPayload("s2", "JOIN_ACK", RoomActor.JoinAckPayload.class).playerToken();
                default -> outbound.findLastPayload("s3", "JOIN_ACK", RoomActor.JoinAckPayload.class).playerToken();
            };
            room.submit(new RoomCommand.ReconnectCommand(firstSession, "rec-hl", firstToken, ClientRole.PLAYER)).join();

            room.submit(new RoomCommand.HostCommand("s1", "st-cup", "START_GAME", Map.of("gameId", "greedy_cup"))).join();
            S2CEnvelope cupEnv = outbound.findLastEnvelope("s1", "STATE_SNAPSHOT");
            int cupPhase = cupEnv.phaseVersion();
            var cupView = (GreedyCupGame.PlayerView) ((RoomActor.StateSnapshotPayload) cupEnv.payload()).gameView();
            String pourerId = cupView.currentTurnPlayerId();
            String pourerSession = "s" + pourerId.substring(1);
            String cupObserver = pourerSession.equals("s1") ? "s2" : "s1";

            // 按住开始注酒 500ms 后突然来电话切后台
            room.submit(new RoomCommand.GameActionCommand(pourerSession, "pour-1", cupPhase, "START_POUR", Map.of())).join();
            clock.advance(Duration.ofMillis(500));
            room.submit(new RoomCommand.AwayCommand(pourerSession, null)).join();
            room.submit(new RoomCommand.DisconnectCommand(pourerSession)).join();

            var afterAwayCup = (GreedyCupGame.PlayerView) outbound
                    .findLastPayload(cupObserver, "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class).gameView();
            assertThat(afterAwayCup.pouring()).isFalse();

            // 满 20 秒后自动跳过到下一位在线玩家，绝不在后台把杯子倒溢
            clock.advance(Duration.ofSeconds(20));
            room.submit(new RoomCommand.TickCommand()).join();
            var skippedCupSnap = outbound.findLastPayload(cupObserver, "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(skippedCupSnap.roomStatus()).isEqualTo("IN_GAME");
            var skippedCupView = (GreedyCupGame.PlayerView) skippedCupSnap.gameView();
            assertThat(skippedCupView.currentTurnPlayerId()).isNotEqualTo(pourerId);
        } finally {
            room.shutdown();
        }
    }

    @Test
    void bombPass_holderGoingAwayFor20SecondsBeforeFuseExpiresAutoPassesToOnlinePlayer() {
        BombPassGame bombGame = new BombPassGame();
        Instant t0 = Instant.parse("2026-12-17T12:30:00Z");
        GameContext ctx = new GameContext("6688", 1, Map.of(), new Random(99));
        // 构造一条 26 秒长引信状态：持弹人 p1 在 t0+1s 切后台，t0+21s（未到 26s 爆炸点）应自动传给在线的 p2
        BombPassGame.State initial = new BombPassGame.State(
                BombPassGame.Phase.TICKING,
                "说出一种烧烤必点的菜",
                Map.of("p1", "甲", "p2", "乙", "p3", "丙"),
                "p1",
                null,
                0,
                t0.toEpochMilli(),
                t0.plusSeconds(26).toEpochMilli(),
                t0.plusMillis(600).toEpochMilli(),
                1,
                null
        );
        // p3 也暂离，验证自动传弹优先传给唯一在线的 p2
        var s1 = bombGame.onPlayerPresenceChanged(initial, ctx, "p3", false, t0.plusMillis(500));
        var s2 = bombGame.onPlayerPresenceChanged(s1.state(), ctx, "p1", false, t0.plusSeconds(1));
        assertThat(s2.state().awaySkipAtMs()).isEqualTo(t0.plusSeconds(21).toEpochMilli());

        var after20s = bombGame.onTick(s2.state(), ctx, t0.plusSeconds(21));
        assertThat(after20s.finished()).isFalse();
        assertThat(after20s.state().holderPlayerId()).isEqualTo("p2");
    }

    @Test
    void shadyVoteAndPenaltyWindow_awayPlayersNeverBlockTableProgress() {
        var clock = new RoomActorAndPipelineIntegrationTest.MutableClock(Instant.parse("2026-12-17T12:40:00Z"));
        var outbound = new RoomActorAndPipelineIntegrationTest.InMemoryOutbound();
        RoomActor room = buildRoom(clock, outbound);

        try {
            room.submit(new RoomCommand.JoinCommand("s1", "j1", "甲", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s2", "j2", "乙", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s3", "j3", "丙", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.HostCommand("s1", "cfg", "SET_ROGUELIKE_CONFIG", Map.of("modifiersEnabled", false))).join();

            // 1. 缺德盲投（MINORITY 少数派模式）：p3 切后台暂离，p1 与 p2 投完后无需等 25s 立即开票，且 p3 不因暂离提前开票被误罚弃权
            room.submit(new RoomCommand.HostCommand("s1", "st-vote", "START_GAME",
                    Map.of("gameId", "shady_vote", "options", Map.of("mode", "MINORITY")))).join();
            int votePhase = outbound.findLastEnvelope("s1", "STATE_SNAPSHOT").phaseVersion();

            room.submit(new RoomCommand.AwayCommand("s3", null)).join();
            room.submit(new RoomCommand.DisconnectCommand("s3")).join();

            room.submit(new RoomCommand.GameActionCommand("s1", "v1", votePhase, "CAST_VOTE", Map.of("targetPlayerId", "p3"))).join();
            room.submit(new RoomCommand.GameActionCommand("s2", "v2", votePhase, "CAST_VOTE", Map.of("targetPlayerId", "p3"))).join();

            var settledVoteSnap = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(settledVoteSnap.roomStatus()).isEqualTo("SUMMARY");
            assertThat(settledVoteSnap.lastPenaltyPlan().entries())
                    .noneMatch(e -> e.reason().contains("超时弃权"));

            // 2. 改命窗口：给在线的 p2 发一张反射盾，p2 受罚进入 PENALTY_WINDOW 后若切后台 AWAY，窗口立即收敛落锤不卡 6 秒
            var p3Token = outbound.findLastPayload("s3", "JOIN_ACK", RoomActor.JoinAckPayload.class).playerToken();
            room.submit(new RoomCommand.ReconnectCommand("s3", "rec-3", p3Token, ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.HostCommand("s1", "back", "BACK_TO_LOBBY", Map.of())).join();
            room.submit(new RoomCommand.HostCommand("s1", "grant", "GRANT_CARD",
                    Map.of("targetPlayerId", "p2", "cardId", ReflectShieldCard.CARD_ID))).join();

            room.submit(new RoomCommand.HostCommand("s1", "st-777", "START_GAME", Map.of("gameId", "blind_777"))).join();
            int blindPhase = outbound.findLastEnvelope("s1", "STATE_SNAPSHOT").phaseVersion();
            room.submit(new RoomCommand.GameActionCommand("s1", "b1", blindPhase, "SUBMIT_TIME", Map.of("elapsedMs", 7770L))).join();
            room.submit(new RoomCommand.GameActionCommand("s3", "b3", blindPhase, "SUBMIT_TIME", Map.of("elapsedMs", 7800L))).join();
            room.submit(new RoomCommand.GameActionCommand("s2", "b2", blindPhase, "SUBMIT_TIME", Map.of("elapsedMs", 12000L))).join();

            var pwSnap = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(pwSnap.roomStatus()).isEqualTo("PENALTY_WINDOW");

            // p2 在改命窗口切走 -> 窗口立即落锤进入 SUMMARY
            room.submit(new RoomCommand.AwayCommand("s2", null)).join();
            var finalSnap = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(finalSnap.roomStatus()).isEqualTo("SUMMARY");
        } finally {
            room.shutdown();
        }
    }
}
