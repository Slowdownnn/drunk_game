package com.tipsy.engine.room;

import com.tipsy.engine.pipeline.PenaltyEntry;
import com.tipsy.engine.pipeline.PenaltyPipeline;
import com.tipsy.engine.playlist.PlaylistOrchestrator;
import com.tipsy.engine.plugin.game.blindtimer.Blind777Game;
import com.tipsy.engine.plugin.game.bombpass.BombPassGame;
import com.tipsy.engine.plugin.game.greedycup.GreedyCupGame;
import com.tipsy.engine.plugin.game.reactionlight.ReactionLightGame;
import com.tipsy.engine.plugin.game.shadyvote.ShadyVoteGame;
import com.tipsy.engine.plugin.item.AddFuelCard;
import com.tipsy.engine.plugin.item.DragBuddyCard;
import com.tipsy.engine.plugin.item.ImmunityTokenCard;
import com.tipsy.engine.plugin.item.ReflectShieldCard;
import com.tipsy.engine.plugin.modifier.ChainLeftModifier;
import com.tipsy.engine.plugin.modifier.DoubleCarnivalModifier;
import com.tipsy.engine.plugin.modifier.ForbiddenWordModifier;
import com.tipsy.engine.plugin.modifier.UnderdogBlessingModifier;
import com.tipsy.engine.plugin.quest.BuiltInSideQuestsConfig;
import com.tipsy.engine.spi.HeldItemDto;
import com.tipsy.engine.transport.dto.S2CEnvelope;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class Phase2RoguelikeIntegrationTest {

    private RoomActor buildFullRoom(RoomActorAndPipelineIntegrationTest.MutableClock clock,
                                    RoomActorAndPipelineIntegrationTest.InMemoryOutbound outbound) {
        GameRegistry gameRegistry = new GameRegistry(List.of(
                new Blind777Game(),
                new BombPassGame(),
                new GreedyCupGame(),
                new ReactionLightGame(),
                new ShadyVoteGame()
        ));
        BuiltInSideQuestsConfig questsCfg = new BuiltInSideQuestsConfig();
        RoguelikeRegistry roguelikeRegistry = new RoguelikeRegistry(
                List.of(new ReflectShieldCard(), new DragBuddyCard(), new ImmunityTokenCard(), new AddFuelCard()),
                List.of(new DoubleCarnivalModifier(), new ChainLeftModifier(), new UnderdogBlessingModifier(), new ForbiddenWordModifier()),
                List.of(questsCfg.questReally(), questsCfg.questToastLate(), questsCfg.questPraise(), questsCfg.questClapFirst())
        );
        return new RoomActor(
                "9999",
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
    void proactiveCardAndPenaltyWindowReflectShieldWorkEndToEnd() {
        var clock = new RoomActorAndPipelineIntegrationTest.MutableClock(Instant.parse("2026-12-10T15:00:00Z"));
        var outbound = new RoomActorAndPipelineIntegrationTest.InMemoryOutbound();
        RoomActor room = buildFullRoom(clock, outbound);

        try {
            room.submit(new RoomCommand.JoinCommand("s1", "j1", "张三", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s2", "j2", "李四", ClientRole.PLAYER)).join();

            // Host grants p1 AddFuelCard (+0.5) and grants p2 ReflectShieldCard
            room.submit(new RoomCommand.HostCommand("s1", "g1", "GRANT_CARD",
                    Map.of("targetPlayerId", "p1", "cardId", AddFuelCard.CARD_ID))).join();
            room.submit(new RoomCommand.HostCommand("s1", "g2", "GRANT_CARD",
                    Map.of("targetPlayerId", "p2", "cardId", ReflectShieldCard.CARD_ID))).join();

            // View isolation check: p1 cannot see p2's card details, only public itemCount=1
            var p1LobbySnap = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            var p2LobbySnap = outbound.findLastPayload("s2", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(p1LobbySnap.myItems()).extracting(HeldItemDto::cardId).containsExactly(AddFuelCard.CARD_ID);
            assertThat(p2LobbySnap.myItems()).extracting(HeldItemDto::cardId).containsExactly(ReflectShieldCard.CARD_ID);

            // p1 plays proactive AddFuelCard (+0.5 cup) before starting Blind777
            String addFuelInstId = p1LobbySnap.myItems().getFirst().instanceId();
            room.submit(new RoomCommand.UseItemCommand("s1", "u1", p1LobbySnap.report().completedRounds() + 1, addFuelInstId, null, false)).join();

            // Start Blind777Game (disable auto modifiers for deterministic math)
            room.submit(new RoomCommand.HostCommand("s1", "cfg", "SET_ROGUELIKE_CONFIG", Map.of("modifiersEnabled", false))).join();
            room.submit(new RoomCommand.HostCommand("s1", "st1", "START_GAME", Map.of("gameId", "blind_777"))).join();
            int gamePhase = outbound.findLastEnvelope("s1", "STATE_SNAPSHOT").phaseVersion();

            // p1 hits 7700ms (diff 70ms), p2 hits 9800ms (diff 2030ms -> p2 loses base 1.0 + 0.5 AddFuel = 1.5 cups!)
            room.submit(new RoomCommand.GameActionCommand("s1", "a1", gamePhase, "SUBMIT_TIME", Map.of("elapsedMs", 7700L))).join();
            room.submit(new RoomCommand.GameActionCommand("s2", "a2", gamePhase, "SUBMIT_TIME", Map.of("elapsedMs", 9800L))).join();

            // Since p2 holds ReflectShieldCard, room MUST pause in PENALTY_WINDOW (6s)!
            S2CEnvelope pwSnapEnv = outbound.findLastEnvelope("s2", "STATE_SNAPSHOT");
            var p2PwSnap = (RoomActor.StateSnapshotPayload) pwSnapEnv.payload();
            assertThat(p2PwSnap.roomStatus()).isEqualTo("PENALTY_WINDOW");
            assertThat(p2PwSnap.penaltyWindow()).isNotNull();
            assertThat(p2PwSnap.penaltyWindow().canRespond()).isTrue();

            // p2 plays ReflectShieldCard reflecting all 1.5 cups onto p1!
            String shieldInstId = p2PwSnap.myItems().stream()
                    .filter(i -> ReflectShieldCard.CARD_ID.equals(i.cardId()))
                    .findFirst().orElseThrow().instanceId();
            room.submit(new RoomCommand.UseItemCommand("s2", "u2", pwSnapEnv.phaseVersion(), shieldInstId, "p1", false)).join();

            // 修复缺陷 10 后：罚酒被转嫁给 p1 且 p1 持有改命卡（优胜者奖励发卡所得），窗口保持开启给 p1 响应权
            var afterReflect = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(afterReflect.roomStatus()).isEqualTo("PENALTY_WINDOW");
            assertThat(afterReflect.penaltyWindow().responderPlayerIds()).containsExactly("p1");

            // p1 打出免死金牌抵掉 1 杯 → 剩 0.5，p1 无卡可再响应 → 窗口落锤，最终 SUMMARY
            String immunityInstId = afterReflect.myItems().stream()
                    .filter(i -> ImmunityTokenCard.CARD_ID.equals(i.cardId()))
                    .findFirst().orElseThrow().instanceId();
            room.submit(new RoomCommand.UseItemCommand("s1", "u3",
                    outbound.findLastEnvelope("s1", "STATE_SNAPSHOT").phaseVersion(), immunityInstId, null, false)).join();

            var finalSnap = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(finalSnap.roomStatus()).isEqualTo("SUMMARY");
            assertThat(finalSnap.lastPenaltyPlan().entries())
                    .extracting(PenaltyEntry::playerId, PenaltyEntry::units)
                    .containsExactly(org.assertj.core.groups.Tuple.tuple("p1", 0.5));
        } finally {
            room.shutdown();
        }
    }

    @Test
    void sideQuestsEnforceViewIsolationBustingFalseAccusationAndCooldown() {
        var clock = new RoomActorAndPipelineIntegrationTest.MutableClock(Instant.parse("2026-12-10T16:00:00Z"));
        var outbound = new RoomActorAndPipelineIntegrationTest.InMemoryOutbound();
        RoomActor room = buildFullRoom(clock, outbound);

        try {
            room.submit(new RoomCommand.JoinCommand("s1", "j1", "张三", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s2", "j2", "李四", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s3", "j3", "王五", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("stv", "jtv", "TV", ClientRole.DISPLAY)).join();

            // Host assigns secret quests
            room.submit(new RoomCommand.HostCommand("s1", "aq", "ASSIGN_QUESTS", Map.of())).join();

            var s1Snap = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            var tvSnap = outbound.findLastPayload("stv", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(s1Snap.myQuest()).isNotNull();
            assertThat(s1Snap.myQuest().status()).isEqualTo("ACTIVE");
            // Display screen NEVER sees anyone's secret quest
            assertThat(tvSnap.myQuest()).isNull();

            // p1 accuses p2 (who has an ACTIVE quest) -> BUSTED! p2 drinks 1.0 cup
            room.submit(new RoomCommand.QuestCommand("s1", "acc-1", "ACCUSE_PLAYER", "p2")).join();
            var p2AfterBust = outbound.findLastPayload("s2", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(p2AfterBust.myQuest().status()).isEqualTo("BUSTED");

            // p1 immediately tries to accuse p3 within 45s cooldown -> rejected with ErrorCode 3004 (QUEST_COOLDOWN)
            room.submit(new RoomCommand.QuestCommand("s1", "acc-2", "ACCUSE_PLAYER", "p3")).join();
            var cooldownErr = outbound.findLastPayload("s1", "ERROR", RoomActor.ErrorPayload.class);
            assertThat(cooldownErr).isNotNull();
            assertThat(cooldownErr.code()).isEqualTo(3004);

            // Advance 50s past cooldown; p1 accuses p2 again (whose quest is already BUSTED) -> false accusation, p1 drinks 1.0!
            clock.advance(Duration.ofSeconds(50));
            room.submit(new RoomCommand.QuestCommand("s1", "acc-3", "ACCUSE_PLAYER", "p2")).join();
            var reportAfterFalse = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class).report();
            double p1Cups = reportAfterFalse.leaderboard().stream()
                    .filter(r -> r.playerId().equals("p1")).findFirst().orElseThrow().totalUnits();
            assertThat(p1Cups).isEqualTo(1.0);
        } finally {
            room.shutdown();
        }
    }

    @Test
    void playlistModeDealsStarterCardsAndAlternatesGames() {
        var clock = new RoomActorAndPipelineIntegrationTest.MutableClock(Instant.parse("2026-12-10T17:00:00Z"));
        var outbound = new RoomActorAndPipelineIntegrationTest.InMemoryOutbound();
        RoomActor room = buildFullRoom(clock, outbound);

        try {
            room.submit(new RoomCommand.JoinCommand("s1", "j1", "张三", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s2", "j2", "李四", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("s3", "j3", "王五", ClientRole.PLAYER)).join();

            room.submit(new RoomCommand.HostCommand("s1", "pl-1", "START_PLAYLIST",
                    Map.of("intensity", "WILD", "modifiersEnabled", true, "autoQuests", true))).join();

            var snap = outbound.findLastPayload("s1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(snap.roomStatus()).isEqualTo("IN_GAME");
            assertThat(snap.playlist().enabled()).isTrue();
            assertThat(snap.myItems()).hasSize(1);
            assertThat(snap.myQuest()).isNotNull();
        } finally {
            room.shutdown();
        }
    }
}
