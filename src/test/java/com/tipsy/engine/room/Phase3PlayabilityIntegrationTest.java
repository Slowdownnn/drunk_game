package com.tipsy.engine.room;

import com.tipsy.engine.pipeline.DrinkPenaltyEvent;
import com.tipsy.engine.pipeline.PenaltyEntry;
import com.tipsy.engine.pipeline.PenaltyPipeline;
import com.tipsy.engine.pipeline.PenaltyPlan;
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
import com.tipsy.engine.plugin.item.SharePainCard;
import com.tipsy.engine.plugin.item.StealCard;
import com.tipsy.engine.plugin.modifier.ChainLeftModifier;
import com.tipsy.engine.plugin.modifier.CritRouletteModifier;
import com.tipsy.engine.plugin.modifier.DoubleCarnivalModifier;
import com.tipsy.engine.plugin.modifier.ForbiddenWordModifier;
import com.tipsy.engine.plugin.modifier.SoberTaxModifier;
import com.tipsy.engine.plugin.modifier.UnderdogBlessingModifier;
import com.tipsy.engine.plugin.quest.BuiltInSideQuestsConfig;
import com.tipsy.engine.report.RoomReportTracker;
import com.tipsy.engine.spi.HeldItemDto;
import com.tipsy.engine.spi.PlayerRef;
import com.tipsy.engine.spi.RoomSnapshot;
import com.tipsy.engine.transport.dto.S2CEnvelope;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class Phase3PlayabilityIntegrationTest {

    private RoomActor buildFullRoom(RoomActorAndPipelineIntegrationTest.MutableClock clock,
                                    RoomActorAndPipelineIntegrationTest.InMemoryOutbound outbound) {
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
                List.of(new ReflectShieldCard(), new DragBuddyCard(), new ImmunityTokenCard(),
                        new AddFuelCard(), new SharePainCard(), new StealCard()),
                List.of(new DoubleCarnivalModifier(), new ChainLeftModifier(), new UnderdogBlessingModifier(),
                        new ForbiddenWordModifier(), new SoberTaxModifier(), new CritRouletteModifier()),
                List.of(questsCfg.questReally(), questsCfg.questToastLate(), questsCfg.questPraise(), questsCfg.questClapFirst())
        );
        return new RoomActor(
                "7788",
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
    void customPromptPriorityAndNonRepeatingQuestionDeckWorkEndToEnd() {
        var clock = new RoomActorAndPipelineIntegrationTest.MutableClock(Instant.parse("2026-12-10T20:00:00Z"));
        var outbound = new RoomActorAndPipelineIntegrationTest.InMemoryOutbound();
        RoomActor room = buildFullRoom(clock, outbound);

        try {
            room.submit(new RoomCommand.JoinCommand("s1", "j1", "甲", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s2", "j2", "乙", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s3", "j3", "丙", ClientRole.PLAYER)).join();

            room.submit(new RoomCommand.HostCommand("s1", "cfg-q", "SET_ROGUELIKE_CONFIG", Map.of("modifiersEnabled", false))).join();
            room.submit(new RoomCommand.SubmitPromptCommand("s2", "sub-1", "SHADY_VOTE", "谁最爱偷看别人手机？")).join();
            var lobbySnap = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(lobbySnap.pendingCustomPrompts()).isEqualTo(1);

            // Round 1 ShadyVote MUST pop the custom prompt first
            room.submit(new RoomCommand.HostCommand("s1", "st1", "START_GAME", Map.of("gameId", "shady_vote"))).join();
            S2CEnvelope snapEnv = outbound.findLastEnvelope("s1", "STATE_SNAPSHOT");
            var view1 = (ShadyVoteGame.PlayerView) ((RoomActor.StateSnapshotPayload) snapEnv.payload()).gameView();
            assertThat(view1.question()).contains("谁最爱偷看别人手机？");

            // Finish round 1
            int pv = snapEnv.phaseVersion();
            room.submit(new RoomCommand.GameActionCommand("s1", "v1", pv, "CAST_VOTE", Map.of("targetPlayerId", "p2"))).join();
            room.submit(new RoomCommand.GameActionCommand("s2", "v2", pv, "CAST_VOTE", Map.of("targetPlayerId", "p2"))).join();
            room.submit(new RoomCommand.GameActionCommand("s3", "v3", pv, "CAST_VOTE", Map.of("targetPlayerId", "p2"))).join();

            // Next 5 rounds of ShadyVote should draw distinct non-repeating built-in questions
            Set<String> seenBuiltIns = new HashSet<>();
            for (int r = 2; r <= 6; r++) {
                room.submit(new RoomCommand.HostCommand("s1", "st-" + r, "START_GAME", Map.of("gameId", "shady_vote"))).join();
                S2CEnvelope se = outbound.findLastEnvelope("s1", "STATE_SNAPSHOT");
                var gv = (ShadyVoteGame.PlayerView) ((RoomActor.StateSnapshotPayload) se.payload()).gameView();
                seenBuiltIns.add(gv.question());

                int pver = se.phaseVersion();
                room.submit(new RoomCommand.GameActionCommand("s1", "va-" + r, pver, "CAST_VOTE", Map.of("targetPlayerId", "p2"))).join();
                room.submit(new RoomCommand.GameActionCommand("s2", "vb-" + r, pver, "CAST_VOTE", Map.of("targetPlayerId", "p2"))).join();
                room.submit(new RoomCommand.GameActionCommand("s3", "vc-" + r, pver, "CAST_VOTE", Map.of("targetPlayerId", "p2"))).join();
            }
            assertThat(seenBuiltIns).hasSize(5);
        } finally {
            room.shutdown();
        }
    }

    @Test
    void sharePainCardStealCardAndSoberTaxModifierWorkCorrectly() {
        var clock = new RoomActorAndPipelineIntegrationTest.MutableClock(Instant.parse("2026-12-10T20:10:00Z"));
        var outbound = new RoomActorAndPipelineIntegrationTest.InMemoryOutbound();
        RoomActor room = buildFullRoom(clock, outbound);

        try {
            // Test SoberTaxModifier directly in pipeline: p1 has 2.0 cups, p2 has 0.0 cups, p3 gets penalized 1.0 -> p2 gets SoberTax +0.5
            PenaltyPipeline pipeline = new PenaltyPipeline();
            RoomSnapshot snap = new RoomSnapshot(
                    "7788",
                    3,
                    List.of(
                            new PlayerRef("p1", "甲", 1, true),
                            new PlayerRef("p2", "乙", 2, true),
                            new PlayerRef("p3", "丙", 3, true)
                    ),
                    Map.of("p1", 2.0, "p2", 0.0, "p3", 1.0),
                    new Random(1)
            );
            PenaltyPlan soberPlan = pipeline.evaluate(
                    List.of(DrinkPenaltyEvent.fromGame("blind_777", "p3", "p1", 1.0, "偏差最大")),
                    snap,
                    List.of(new SoberTaxModifier())
            );
            assertThat(soberPlan.entries())
                    .extracting(PenaltyEntry::playerId, PenaltyEntry::units)
                    .containsExactlyInAnyOrder(
                            org.assertj.core.groups.Tuple.tuple("p3", 1.0),
                            org.assertj.core.groups.Tuple.tuple("p2", 0.5)
                    );

            // Test StealCard + SharePainCard end-to-end inside RoomActor
            room.submit(new RoomCommand.JoinCommand("s1", "j1", "甲", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s2", "j2", "乙", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s3", "j3", "丙", ClientRole.PLAYER)).join();

            room.submit(new RoomCommand.HostCommand("s1", "cfg", "SET_ROGUELIKE_CONFIG", Map.of("modifiersEnabled", false))).join();
            room.submit(new RoomCommand.HostCommand("s1", "g1", "GRANT_CARD",
                    Map.of("targetPlayerId", "p1", "cardId", StealCard.CARD_ID))).join();
            room.submit(new RoomCommand.HostCommand("s1", "g2", "GRANT_CARD",
                    Map.of("targetPlayerId", "p2", "cardId", SharePainCard.CARD_ID))).join();

            // p1 steals SharePainCard from p2!
            var p1Snap = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            String stealInstId = p1Snap.myItems().getFirst().instanceId();
            room.submit(new RoomCommand.UseItemCommand("s1", "u1", 1, stealInstId, "p2", false)).join();

            var p1AfterSteal = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            var p2AfterSteal = outbound.findLastPayload("s2", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(p1AfterSteal.myItems()).extracting(HeldItemDto::cardId).containsExactly(SharePainCard.CARD_ID);
            assertThat(p2AfterSteal.myItems()).isEmpty();

            // Play Blind777 where p1 intentionally loses, then triggers SharePainCard in PENALTY_WINDOW!
            room.submit(new RoomCommand.HostCommand("s1", "st1", "START_GAME", Map.of("gameId", "blind_777"))).join();
            int pv = outbound.findLastEnvelope("s1", "STATE_SNAPSHOT").phaseVersion();
            room.submit(new RoomCommand.GameActionCommand("s1", "a1", pv, "SUBMIT_TIME", Map.of("elapsedMs", 15000L))).join();
            room.submit(new RoomCommand.GameActionCommand("s2", "a2", pv, "SUBMIT_TIME", Map.of("elapsedMs", 7770L))).join();
            room.submit(new RoomCommand.GameActionCommand("s3", "a3", pv, "SUBMIT_TIME", Map.of("elapsedMs", 7800L))).join();

            S2CEnvelope pwEnv = outbound.findLastEnvelope("s1", "STATE_SNAPSHOT");
            var pwSnap = (RoomActor.StateSnapshotPayload) pwEnv.payload();
            assertThat(pwSnap.roomStatus()).isEqualTo("PENALTY_WINDOW");

            String shareInstId = pwSnap.myItems().getFirst().instanceId();
            room.submit(new RoomCommand.UseItemCommand("s1", "u2", pwEnv.phaseVersion(), shareInstId, null, false)).join();

            // 修复缺陷 10 后：均贫富让全桌成为受罚者，若有人持奖励发卡所得的改命卡，窗口会保持开启；
            // 推进时钟 7 秒让窗口超时自动落锤，再断言最终结算
            var afterShare = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            if ("PENALTY_WINDOW".equals(afterShare.roomStatus())) {
                clock.advance(java.time.Duration.ofSeconds(7));
                room.enqueueTick();
                // SyncCommand 仅为等待 mailbox 串行处理完上面的 Tick，不产生快照副作用
                room.submit(new RoomCommand.SyncCommand("s1", "sync-after-window")).join();
            }

            var summary = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(summary.roomStatus()).isEqualTo("SUMMARY");
            assertThat(summary.lastPenaltyPlan().entries())
                    .extracting(PenaltyEntry::playerId, PenaltyEntry::units)
                    .containsExactlyInAnyOrder(
                            org.assertj.core.groups.Tuple.tuple("p1", 0.5),
                            org.assertj.core.groups.Tuple.tuple("p2", 0.5),
                            org.assertj.core.groups.Tuple.tuple("p3", 0.5)
                    );
            assertThat(summary.report().awards()).extracting(RoomReportTracker.AwardTitle::title)
                    .contains("战术阴人大师");
        } finally {
            room.shutdown();
        }
    }

    @Test
    void questVerificationPollApprovesAndRejectsAndTriggersAwardsCeremony() {
        var clock = new RoomActorAndPipelineIntegrationTest.MutableClock(Instant.parse("2026-12-10T20:20:00Z"));
        var outbound = new RoomActorAndPipelineIntegrationTest.InMemoryOutbound();
        RoomActor room = buildFullRoom(clock, outbound);

        try {
            room.submit(new RoomCommand.JoinCommand("s1", "j1", "甲", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s2", "j2", "乙", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s3", "j3", "丙", ClientRole.PLAYER)).join();

            room.submit(new RoomCommand.HostCommand("s1", "aq", "ASSIGN_QUESTS", Map.of())).join();

            // 1. p1 claims complete -> opens 12s QuestVerificationDto poll
            room.submit(new RoomCommand.QuestCommand("s1", "cl-1", "CLAIM_COMPLETE", null)).join();
            var p2Snap = outbound.findLastPayload("s2", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(p2Snap.questVerification()).isNotNull();
            assertThat(p2Snap.questVerification().canVote()).isTrue();

            // p2 & p3 both approve -> resolves immediately, others drink 0.5, p1 earns spy_actor!
            room.submit(new RoomCommand.QuestCommand("s2", "vq-2", "VOTE_QUEST", null, true)).join();
            room.submit(new RoomCommand.QuestCommand("s3", "vq-3", "VOTE_QUEST", null, true)).join();

            var afterApprove = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(afterApprove.questVerification()).isNull();
            assertThat(afterApprove.myQuest().status()).isEqualTo("COMPLETED");
            assertThat(afterApprove.report().awards()).extracting(RoomReportTracker.AwardTitle::title)
                    .contains("潜伏影帝");

            // 2. p2 claims complete -> p1 & p3 both reject -> p2 drinks 0.5 for bluffing!
            room.submit(new RoomCommand.QuestCommand("s2", "cl-2", "CLAIM_COMPLETE", null)).join();
            room.submit(new RoomCommand.QuestCommand("s1", "vq-4", "VOTE_QUEST", null, false)).join();
            room.submit(new RoomCommand.QuestCommand("s3", "vq-5", "VOTE_QUEST", null, false)).join();

            var afterReject = outbound.findLastPayload("s2", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(afterReject.myQuest().status()).isEqualTo("BUSTED");
            double p2Cups = afterReject.report().leaderboard().stream()
                    .filter(r -> r.playerId().equals("p2")).findFirst().orElseThrow().totalUnits();
            // 0.5 from p1's quest + 0.5 from p2's rejected bluff = 1.0
            assertThat(p2Cups).isEqualTo(1.0);

            // 3. Host broadcasts SHOW_AWARDS ceremony
            room.submit(new RoomCommand.HostCommand("s1", "aw-1", "SHOW_AWARDS", Map.of())).join();
            S2CEnvelope ceremonyEnv = outbound.findLastEnvelope("s1", "AWARDS_CEREMONY");
            assertThat(ceremonyEnv).isNotNull();
            var ceremonyReport = (RoomReportTracker.ReportView) ceremonyEnv.payload();
            assertThat(ceremonyReport.awards()).isNotEmpty();
        } finally {
            room.shutdown();
        }
    }
}
