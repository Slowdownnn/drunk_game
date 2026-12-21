package com.tipsy.engine.room;

import com.tipsy.engine.pipeline.PenaltyPipeline;
import com.tipsy.engine.playlist.PlaylistOrchestrator;
import com.tipsy.engine.plugin.game.blindtimer.Blind777Game;
import com.tipsy.engine.plugin.game.bombpass.BombPassGame;
import com.tipsy.engine.plugin.game.greedycup.GreedyCupGame;
import com.tipsy.engine.plugin.game.highlow.HighLowGame;
import com.tipsy.engine.plugin.game.numberclash.NumberClashGame;
import com.tipsy.engine.plugin.game.reactionlight.ReactionLightGame;
import com.tipsy.engine.plugin.game.shadyvote.ShadyVoteGame;
import com.tipsy.engine.plugin.game.silentactor.SilentActorGame;
import com.tipsy.engine.plugin.game.teamsync.TeamSyncGame;
import com.tipsy.engine.plugin.item.ReflectShieldCard;
import com.tipsy.engine.transport.dto.S2CEnvelope;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class Phase4BHostControlsAndSpectatorIntegrationTest {

    private RoomActor buildRoom(
            RoomActorAndPipelineIntegrationTest.MutableClock clock,
            RoomActorAndPipelineIntegrationTest.InMemoryOutbound outbound
    ) {
        GameRegistry gameRegistry = new GameRegistry(List.of(
                new Blind777Game(),
                new BombPassGame(),
                new GreedyCupGame(),
                new HighLowGame(),
                new NumberClashGame(),
                new ReactionLightGame(),
                new ShadyVoteGame(),
                new SilentActorGame(),
                new TeamSyncGame()
        ));
        RoguelikeRegistry roguelikeRegistry = new RoguelikeRegistry(
                List.of(new ReflectShieldCard()),
                List.of(),
                List.of()
        );
        return new RoomActor(
                "4848",
                clock,
                gameRegistry,
                roguelikeRegistry,
                new PlaylistOrchestrator(),
                new PenaltyPipeline(),
                outbound,
                new Random(42)
        );
    }

    @Test
    void hostSkipCurrentTurn_worksInHighLowGreedyCupAndBombPassAndRejectsUnsupportedGames() {
        var clock = new RoomActorAndPipelineIntegrationTest.MutableClock(Instant.parse("2026-12-21T10:00:00Z"));
        var outbound = new RoomActorAndPipelineIntegrationTest.InMemoryOutbound();
        RoomActor room = buildRoom(clock, outbound);

        try {
            room.submit(new RoomCommand.JoinCommand("s1", "j1", "房主", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s2", "j2", "酒友乙", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s3", "j3", "酒友丙", ClientRole.PLAYER)).join();

            // 1. 高低牌：支持跳过当前人，跳过后回合流转且不炸酒池
            room.submit(new RoomCommand.HostCommand("s1", "st-hl", "START_GAME", Map.of("gameId", "high_low"))).join();
            var hlSnap = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(hlSnap.stageControls()).isNotNull();
            assertThat(hlSnap.stageControls().canSkipTurn()).isTrue();
            assertThat(hlSnap.stageControls().canRerollPrompt()).isFalse();
            String hlBefore = ((HighLowGame.PlayerView) hlSnap.gameView()).currentTurnPlayerId();

            room.submit(new RoomCommand.HostCommand("s1", "skip-hl", "SKIP_CURRENT_TURN", Map.of())).join();
            var hlAfterSnap = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(hlAfterSnap.roomStatus()).isEqualTo("IN_GAME");
            assertThat(((HighLowGame.PlayerView) hlAfterSnap.gameView()).currentTurnPlayerId()).isNotEqualTo(hlBefore);

            // 2. 贪心倒酒杯：支持跳过当前人（含正在按住倒酒状态也会安全取消）
            room.submit(new RoomCommand.HostCommand("s1", "b1", "BACK_TO_LOBBY", Map.of())).join();
            room.submit(new RoomCommand.HostCommand("s1", "st-cup", "START_GAME", Map.of("gameId", "greedy_cup"))).join();
            S2CEnvelope cupEnv = outbound.findLastEnvelope("s1", "STATE_SNAPSHOT");
            var cupBeforeView = (GreedyCupGame.PlayerView) ((RoomActor.StateSnapshotPayload) cupEnv.payload()).gameView();
            String pourerSess = "s" + cupBeforeView.currentTurnPlayerId().substring(1);
            room.submit(new RoomCommand.GameActionCommand(pourerSess, "p-start", cupEnv.phaseVersion(), "START_POUR", Map.of())).join();

            room.submit(new RoomCommand.HostCommand("s1", "skip-cup", "SKIP_CURRENT_TURN", Map.of())).join();
            var cupAfterView = (GreedyCupGame.PlayerView) outbound
                    .findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class).gameView();
            assertThat(cupAfterView.pouring()).isFalse();
            assertThat(cupAfterView.currentTurnPlayerId()).isNotEqualTo(cupBeforeView.currentTurnPlayerId());

            // 3. 定时炸弹：支持跳过当前持弹人强制传出
            room.submit(new RoomCommand.HostCommand("s1", "b2", "BACK_TO_LOBBY", Map.of())).join();
            room.submit(new RoomCommand.HostCommand("s1", "st-bomb", "START_GAME", Map.of("gameId", "bomb_pass"))).join();
            var bombSnap = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(bombSnap.stageControls().canSkipTurn()).isTrue();
            assertThat(bombSnap.stageControls().canRerollPrompt()).isTrue();
            String bombBeforeHolder = ((BombPassGame.PlayerView) bombSnap.gameView()).holderPlayerId();

            room.submit(new RoomCommand.HostCommand("s1", "skip-bomb", "SKIP_CURRENT_TURN", Map.of())).join();
            var bombAfterView = (BombPassGame.PlayerView) outbound
                    .findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class).gameView();
            assertThat(bombAfterView.holderPlayerId()).isNotEqualTo(bombBeforeHolder);

            // 4. 盲测 7.77s：不支持跳过当前人，应回错误码 2001
            room.submit(new RoomCommand.HostCommand("s1", "b3", "BACK_TO_LOBBY", Map.of())).join();
            room.submit(new RoomCommand.HostCommand("s1", "st-777", "START_GAME", Map.of("gameId", "blind_777"))).join();
            var blindSnap = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(blindSnap.stageControls().canSkipTurn()).isFalse();
            room.submit(new RoomCommand.HostCommand("s1", "skip-777", "SKIP_CURRENT_TURN", Map.of())).join();
            var err = outbound.findLastPayload("s1", "ERROR", RoomActor.ErrorPayload.class);
            assertThat(err.code()).isEqualTo(2001);
        } finally {
            room.shutdown();
        }
    }

    @Test
    void hostRerollPrompt_changesQuestionClearsVotesAndAdvancesPhaseVersion() {
        var clock = new RoomActorAndPipelineIntegrationTest.MutableClock(Instant.parse("2026-12-21T10:10:00Z"));
        var outbound = new RoomActorAndPipelineIntegrationTest.InMemoryOutbound();
        RoomActor room = buildRoom(clock, outbound);

        try {
            room.submit(new RoomCommand.JoinCommand("s1", "j1", "甲", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s2", "j2", "乙", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s3", "j3", "丙", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s4", "j4", "丁", ClientRole.PLAYER)).join();

            // 1. 缺德盲投：p1 先投了一票，房主点【换一题】后旧票清空、phaseVersion 递增、题面更新
            room.submit(new RoomCommand.HostCommand("s1", "st-vote", "START_GAME", Map.of("gameId", "shady_vote"))).join();
            S2CEnvelope beforeVoteEnv = outbound.findLastEnvelope("s1", "STATE_SNAPSHOT");
            int oldPhase = beforeVoteEnv.phaseVersion();
            String oldQuestion = ((ShadyVoteGame.PlayerView) ((RoomActor.StateSnapshotPayload) beforeVoteEnv.payload()).gameView()).question();

            room.submit(new RoomCommand.GameActionCommand("s1", "v1", oldPhase, "CAST_VOTE", Map.of("targetPlayerId", "p2"))).join();
            room.submit(new RoomCommand.HostCommand("s1", "reroll-v", "REROLL_PROMPT", Map.of())).join();

            S2CEnvelope afterVoteEnv = outbound.findLastEnvelope("s1", "STATE_SNAPSHOT");
            assertThat(afterVoteEnv.phaseVersion()).isGreaterThan(oldPhase);
            var afterVoteView = (ShadyVoteGame.PlayerView) ((RoomActor.StateSnapshotPayload) afterVoteEnv.payload()).gameView();
            assertThat(afterVoteView.question()).isNotEqualTo(oldQuestion);
            assertThat(afterVoteView.votedPlayerIds()).isEmpty();

            // 携带旧 phaseVersion 的投票应被版本锁拦截（2003），防止针对旧题的延迟点击误投到新题
            room.submit(new RoomCommand.GameActionCommand("s2", "stale-v2", oldPhase, "CAST_VOTE", Map.of("targetPlayerId", "p3"))).join();
            var staleErr = outbound.findLastPayload("s2", "ERROR", RoomActor.ErrorPayload.class);
            assertThat(staleErr.code()).isEqualTo(2003);

            // 2. 红蓝默契：支持换一题并清空旧选项
            room.submit(new RoomCommand.HostCommand("s1", "b1", "BACK_TO_LOBBY", Map.of())).join();
            room.submit(new RoomCommand.HostCommand("s1", "st-ts", "START_GAME", Map.of("gameId", "team_sync"))).join();
            S2CEnvelope tsEnv = outbound.findLastEnvelope("s1", "STATE_SNAPSHOT");
            var tsBefore = (TeamSyncGame.PlayerView) ((RoomActor.StateSnapshotPayload) tsEnv.payload()).gameView();
            room.submit(new RoomCommand.GameActionCommand("s1", "c1", tsEnv.phaseVersion(), "CHOOSE_OPTION", Map.of("choice", "A"))).join();

            room.submit(new RoomCommand.HostCommand("s1", "reroll-ts", "REROLL_PROMPT", Map.of())).join();
            var tsAfter = (TeamSyncGame.PlayerView) outbound
                    .findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class).gameView();
            assertThat(tsAfter.submittedPlayerIds()).isEmpty();
            assertThat(tsAfter.topic() + tsAfter.optionA()).isNotEqualTo(tsBefore.topic() + tsBefore.optionA());
        } finally {
            room.shutdown();
        }
    }

    @Test
    void transferHostAndRename_workCleanlyWithStageAndPermissionGuards() {
        var clock = new RoomActorAndPipelineIntegrationTest.MutableClock(Instant.parse("2026-12-21T10:20:00Z"));
        var outbound = new RoomActorAndPipelineIntegrationTest.InMemoryOutbound();
        RoomActor room = buildRoom(clock, outbound);

        try {
            room.submit(new RoomCommand.JoinCommand("s1", "j1", "原房主", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s2", "j2", "酒友乙", ClientRole.PLAYER)).join();

            // 1. 大厅改名：同步更新玩家列表与战报账本昵称
            room.submit(new RoomCommand.RenameCommand("s2", "rn-1", "微醺战神")).join();
            var afterRename = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(afterRename.players())
                    .anyMatch(p -> p.playerId().equals("p2") && p.nickname().equals("微醺战神"));
            assertThat(afterRename.report().leaderboard())
                    .anyMatch(r -> r.playerId().equals("p2") && r.nickname().equals("微醺战神"));

            // 2. 房主移交给 p2：p1 失去房主权限，p2 获得房主权限
            room.submit(new RoomCommand.HostCommand("s1", "tf-1", "TRANSFER_HOST", Map.of("targetPlayerId", "p2"))).join();
            var s1Snap = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            var s2Snap = outbound.findLastPayload("s2", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(s1Snap.selfIsHost()).isFalse();
            assertThat(s2Snap.selfIsHost()).isTrue();

            // 原房主再发房主指令应被拒绝（1004）
            room.submit(new RoomCommand.HostCommand("s1", "unauth", "START_GAME", Map.of("gameId", "blind_777"))).join();
            var hostErr = outbound.findLastPayload("s1", "ERROR", RoomActor.ErrorPayload.class);
            assertThat(hostErr.code()).isEqualTo(1004);

            // 新房主开局后，局内不允许改名（2001）
            room.submit(new RoomCommand.HostCommand("s2", "st-777", "START_GAME", Map.of("gameId", "blind_777"))).join();
            room.submit(new RoomCommand.RenameCommand("s1", "rn-ingame", "改名失败")).join();
            var stageErr = outbound.findLastPayload("s1", "ERROR", RoomActor.ErrorPayload.class);
            assertThat(stageErr.code()).isEqualTo(2001);
        } finally {
            room.shutdown();
        }
    }

    @Test
    void lateJoinDuringGame_marksNewPlayerAsSpectatorAndAutoIncludesInNextRound() {
        var clock = new RoomActorAndPipelineIntegrationTest.MutableClock(Instant.parse("2026-12-21T10:30:00Z"));
        var outbound = new RoomActorAndPipelineIntegrationTest.InMemoryOutbound();
        RoomActor room = buildRoom(clock, outbound);

        try {
            room.submit(new RoomCommand.JoinCommand("s1", "j1", "甲", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s2", "j2", "乙", ClientRole.PLAYER)).join();

            room.submit(new RoomCommand.HostCommand("s1", "st-1", "START_GAME", Map.of("gameId", "blind_777"))).join();
            int phase1 = outbound.findLastEnvelope("s1", "STATE_SNAPSHOT").phaseVersion();

            // 局中突然扫码入座的 p3：应被标记为 selfSpectating=true，老玩家 selfSpectating=false
            room.submit(new RoomCommand.JoinCommand("s3", "j3", "迟到丙", ClientRole.PLAYER)).join();
            var p1Snap = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            var p3Snap = outbound.findLastPayload("s3", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(p1Snap.selfSpectating()).isFalse();
            assertThat(p3Snap.selfSpectating()).isTrue();
            assertThat(p3Snap.roomStatus()).isEqualTo("IN_GAME");

            // 完成本局后：中途围观者 p3 绝不能白嫖优胜者道具卡；房主直接开下一局时 p3 自动纳入参战名单
            room.submit(new RoomCommand.GameActionCommand("s1", "b1", phase1, "SUBMIT_TIME", Map.of("elapsedMs", 7770L))).join();
            room.submit(new RoomCommand.GameActionCommand("s2", "b2", phase1, "SUBMIT_TIME", Map.of("elapsedMs", 9500L))).join();

            var p3AfterR1 = outbound.findLastPayload("s3", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(p3AfterR1.myItems()).isEmpty();

            room.submit(new RoomCommand.HostCommand("s1", "st-2", "START_GAME", Map.of("gameId", "silent_actor"))).join();
            var p1ObserveSnap = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            var p3NextRoundSnap = outbound.findLastPayload("s3", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(p3NextRoundSnap.roomStatus()).isEqualTo("IN_GAME");
            assertThat(p3NextRoundSnap.selfSpectating()).isFalse();
            assertThat(p1ObserveSnap.stageControls().canAdvancePhase()).isTrue();

            // 房主在观察期一键【进入指认】，立即切换至 VOTING 且 canAdvancePhase 收起
            room.submit(new RoomCommand.HostCommand("s1", "adv-sa", "ADVANCE_PHASE", Map.of())).join();
            var p1VoteSnap = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(((SilentActorGame.PlayerView) p1VoteSnap.gameView()).phase()).isEqualTo("VOTING");
            assertThat(p1VoteSnap.stageControls().canAdvancePhase()).isFalse();
        } finally {
            room.shutdown();
        }
    }
}
