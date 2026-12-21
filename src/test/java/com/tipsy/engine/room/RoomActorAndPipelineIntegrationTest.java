package com.tipsy.engine.room;

import com.tipsy.engine.pipeline.DrinkPenaltyEvent;
import com.tipsy.engine.pipeline.PenaltyEntry;
import com.tipsy.engine.pipeline.PenaltyPipeline;
import com.tipsy.engine.pipeline.PenaltyPlan;
import com.tipsy.engine.plugin.game.blindtimer.Blind777Game;
import com.tipsy.engine.plugin.game.bombpass.BombPassGame;
import com.tipsy.engine.plugin.game.greedycup.GreedyCupGame;
import com.tipsy.engine.plugin.game.shadyvote.ShadyVoteGame;
import com.tipsy.engine.spi.GameContext;
import com.tipsy.engine.spi.GameMeta;
import com.tipsy.engine.spi.GameStepResult;
import com.tipsy.engine.spi.MiniGame;
import com.tipsy.engine.spi.ModifierHook;
import com.tipsy.engine.spi.PaceTag;
import com.tipsy.engine.spi.PlayerAction;
import com.tipsy.engine.spi.PlayerRef;
import com.tipsy.engine.spi.RoomSnapshot;
import com.tipsy.engine.transport.dto.S2CEnvelope;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

class RoomActorAndPipelineIntegrationTest {

    @Test
    void penaltyPipeline_appliesModifierHooksOrthogonally() {
        PenaltyPipeline pipeline = new PenaltyPipeline();
        RoomSnapshot snapshot = new RoomSnapshot("8866", 1, List.of(
                new PlayerRef("p1", "张三", 1, true),
                new PlayerRef("p2", "李四", 2, true)
        ));

        ModifierHook doubleHook = new ModifierHook() {
            @Override public String id() { return "double_penalty"; }
            @Override public String name() { return "双倍狂欢"; }
            @Override public String announcement() { return "所有罚酒翻倍！"; }

            @Override
            public PenaltyPlan onPenalty(PenaltyPlan plan, RoomSnapshot snap) {
                List<PenaltyEntry> doubled = plan.entries().stream()
                        .map(e -> new PenaltyEntry(e.playerId(), e.nickname(), e.units() * 2, e.reason() + " [天灾翻倍]", e.tags()))
                        .toList();
                return new PenaltyPlan(plan.planId(), plan.originEvents(), doubled, plan.causalChain(), plan.interceptable());
            }
        };

        PenaltyPlan result = pipeline.evaluate(
                List.of(DrinkPenaltyEvent.fromGame("greedy_cup", "p1", "p2", 1.5, "注入 +3 至 93（溢出线 93 · 高水位基础1.5杯）")),
                snapshot,
                List.of(doubleHook),
                0.5,
                "李四 火上浇油"
        );

        assertThat(result.entries()).hasSize(1);
        assertThat(result.entries().getFirst().nickname()).isEqualTo("张三");
        assertThat(result.entries().getFirst().units()).isEqualTo(4.0);
        assertThat(result.causalChain()).first().isEqualTo("基础 1.5杯");
        assertThat(result.causalChain()).contains("李四 火上浇油 +0.5杯");

        // 无天灾、无道具的普通局也必须亮出基础杯数
        PenaltyPlan plainResult = pipeline.evaluate(
                List.of(DrinkPenaltyEvent.fromGame("bomb_pass", "p2", "p1", 1.0, "炸弹在手中引爆")),
                snapshot,
                List.of()
        );
        assertThat(plainResult.causalChain()).containsExactly("基础 1杯");
    }

    @Test
    void roomActor_handlesConcurrentJoinsReconnectIdempotencyAndPluginCrashIsolation() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-10T14:00:00Z"));
        GameRegistry registry = new GameRegistry(List.of(
                new Blind777Game(),
                new BombPassGame(),
                new ShadyVoteGame(),
                new GreedyCupGame(),
                new ExplodingBuggyGame()
        ));
        InMemoryOutbound outbound = new InMemoryOutbound();
        RoomActor room = new RoomActor("8866", clock, registry, new PenaltyPipeline(), outbound);

        try {
            // 1. 4 players join concurrently + 1 DISPLAY joins
            List<CompletableFuture<Void>> joins = new ArrayList<>();
            for (int i = 1; i <= 4; i++) {
                joins.add(room.submit(new RoomCommand.JoinCommand("sess-" + i, "join-" + i, "酒友" + i, ClientRole.PLAYER)));
            }
            joins.add(room.submit(new RoomCommand.JoinCommand("sess-tv", "join-tv", "TV", ClientRole.DISPLAY)));
            CompletableFuture.allOf(joins.toArray(CompletableFuture[]::new)).join();

            RoomActor.JoinAckPayload p1Ack = outbound.findLastPayload("sess-1", "JOIN_ACK", RoomActor.JoinAckPayload.class);
            RoomActor.JoinAckPayload p2Ack = outbound.findLastPayload("sess-2", "JOIN_ACK", RoomActor.JoinAckPayload.class);
            assertThat(p1Ack).isNotNull();
            assertThat(p1Ack.host()).isTrue();
            assertThat(p2Ack).isNotNull();

            // 2. Host starts Blind777Game
            room.submit(new RoomCommand.HostCommand("sess-1", "start-1", "START_GAME", Map.of("gameId", "blind_777"))).join();
            S2CEnvelope snapEnv = outbound.findLastEnvelope("sess-1", "STATE_SNAPSHOT");
            int activePhase = snapEnv.phaseVersion();

            // 3. Player 2 disconnects (locks phone) and reconnects with playerToken on a new WebSocket session
            room.submit(new RoomCommand.DisconnectCommand("sess-2")).join();
            clock.advance(Duration.ofSeconds(10));
            room.submit(new RoomCommand.ReconnectCommand("sess-2-new", "rec-2", p2Ack.playerToken(), ClientRole.PLAYER)).join();

            RoomActor.StateSnapshotPayload p2Restored = outbound.findLastPayload(
                    "sess-2-new", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(p2Restored.roomStatus()).isEqualTo("IN_GAME");
            assertThat(p2Restored.selfPlayerId()).isEqualTo(p2Ack.playerId());

            // 4. Rapid double-tap with identical reqId is deduplicated cleanly; stale phaseVersion is rejected
            room.submit(new RoomCommand.GameActionCommand("sess-1", "dup-req", activePhase, "SUBMIT_TIME", Map.of("elapsedMs", 7760))).join();
            room.submit(new RoomCommand.GameActionCommand("sess-1", "dup-req", activePhase, "SUBMIT_TIME", Map.of("elapsedMs", 1000))).join();
            room.submit(new RoomCommand.GameActionCommand("sess-2-new", "stale-req", activePhase - 1, "SUBMIT_TIME", Map.of("elapsedMs", 7700))).join();

            RoomActor.ErrorPayload staleErr = outbound.findLastPayload("sess-2-new", "ERROR", RoomActor.ErrorPayload.class);
            assertThat(staleErr).isNotNull();
            assertThat(staleErr.code()).isEqualTo(2003);

            // Remaining players finish the round
            room.submit(new RoomCommand.GameActionCommand("sess-2-new", "act-2", activePhase, "SUBMIT_TIME", Map.of("elapsedMs", 7900))).join();
            room.submit(new RoomCommand.GameActionCommand("sess-3", "act-3", activePhase, "SUBMIT_TIME", Map.of("elapsedMs", 8200))).join();
            room.submit(new RoomCommand.GameActionCommand("sess-4", "act-4", activePhase, "SUBMIT_TIME", Map.of("elapsedMs", 9500))).join();

            RoomActor.StateSnapshotPayload summarySnap = outbound.findLastPayload(
                    "sess-1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(summarySnap.roomStatus()).isEqualTo("SUMMARY");
            assertThat(summarySnap.report().completedRounds()).isEqualTo(1);
            assertThat(summarySnap.lastPenaltyPlan().entries()).hasSize(1);

            // 5. Fault isolation: starting a buggy game that throws RuntimeException safely rolls back to LOBBY (code 9001)
            room.submit(new RoomCommand.HostCommand("sess-1", "start-bug", "START_GAME", Map.of("gameId", "buggy_crash"))).join();
            S2CEnvelope bugSnap = outbound.findLastEnvelope("sess-1", "STATE_SNAPSHOT");
            room.submit(new RoomCommand.GameActionCommand("sess-1", "boom-act", bugSnap.phaseVersion(), "CRASH_NOW", Map.of())).join();

            RoomActor.ErrorPayload isolatedErr = outbound.findLastPayload("sess-1", "ERROR", RoomActor.ErrorPayload.class);
            RoomActor.StateSnapshotPayload recoveredSnap = outbound.findLastPayload(
                    "sess-1", "STATE_SNAPSHOT", RoomActor.StateSnapshotPayload.class);
            assertThat(isolatedErr.code()).isEqualTo(9001);
            assertThat(recoveredSnap.roomStatus()).isEqualTo("LOBBY");
        } finally {
            room.shutdown();
        }
    }

    @Test
    void roomActor_syncCommandDeliversLatestSnapshotAndAdvancesBroadcastSeq() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-11T15:50:00Z"));
        GameRegistry registry = new GameRegistry(List.of(
                new Blind777Game(),
                new BombPassGame(),
                new ShadyVoteGame(),
                new GreedyCupGame()
        ));
        InMemoryOutbound outbound = new InMemoryOutbound();
        RoomActor room = new RoomActor("8877", clock, registry, new PenaltyPipeline(), outbound);

        try {
            room.submit(new RoomCommand.JoinCommand("sess-1", "j1", "甲", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.JoinCommand("sess-2", "j2", "乙", ClientRole.PLAYER)).join();
            room.submit(new RoomCommand.HostCommand("sess-1", "st1", "START_GAME", Map.of("gameId", "blind_777"))).join();

            long broadcastSeqAfterStart = room.currentSnapshotSeq();
            assertThat(broadcastSeqAfterStart).isGreaterThan(0);

            room.submit(new RoomCommand.SyncCommand("sess-2", "sync-1")).join();
            // 修复缺陷 3 后：SYNC 下发的快照 seq 必须推进 lastBroadcastSnapshotSeq，
            // 否则随后 HTTP /sync 会下发更小的 seq，被前端按乱序丢弃
            assertThat(room.currentSnapshotSeq()).isEqualTo(broadcastSeqAfterStart + 1);

            S2CEnvelope syncEnv = outbound.findLastEnvelope("sess-2", "STATE_SNAPSHOT");
            assertThat(syncEnv).isNotNull();
            assertThat(syncEnv.reqId()).isEqualTo("sync-1");
            assertThat(((RoomActor.StateSnapshotPayload) syncEnv.payload()).roomStatus()).isEqualTo("IN_GAME");

            room.submit(new RoomCommand.SyncCommand("unknown-sess", "sync-bad")).join();
            RoomActor.ErrorPayload err = outbound.findLastPayload("unknown-sess", "ERROR", RoomActor.ErrorPayload.class);
            assertThat(err).isNotNull();
            assertThat(err.code()).isEqualTo(1003);
        } finally {
            room.shutdown();
        }
    }

    @GameMeta(id = "buggy_crash", name = "故障测试桩", shortRule = "测试异常隔离", pace = PaceTag.FAST_WARMUP)
    static class ExplodingBuggyGame implements MiniGame<String> {
        @Override
        public GameStepResult<String> onStart(GameContext ctx, List<PlayerRef> players, Instant now) {
            return GameStepResult.running("OK", null);
        }

        @Override
        public GameStepResult<String> onAction(String state, GameContext ctx, PlayerAction action, Instant now) {
            throw new IllegalStateException("Simulated plugin NPE/crash");
        }

        @Override public Object buildPlayerView(String state, String viewerPlayerId) { return Map.of(); }
        @Override public Object buildScreenView(String state) { return Map.of(); }
    }

    static class InMemoryOutbound implements RoomOutboundPort {
        private final Map<String, List<S2CEnvelope>> inbox = new ConcurrentHashMap<>();

        @Override
        public void sendToSession(String sessionId, S2CEnvelope envelope) {
            inbox.computeIfAbsent(sessionId, k -> new CopyOnWriteArrayList<>()).add(envelope);
        }

        S2CEnvelope findLastEnvelope(String sessionId, String type) {
            List<S2CEnvelope> list = inbox.getOrDefault(sessionId, List.of());
            for (int i = list.size() - 1; i >= 0; i--) {
                if (type.equals(list.get(i).type())) {
                    return list.get(i);
                }
            }
            return null;
        }

        <T> T findLastPayload(String sessionId, String type, Class<T> cls) {
            S2CEnvelope env = findLastEnvelope(sessionId, type);
            return env != null ? cls.cast(env.payload()) : null;
        }
    }

    static class MutableClock extends Clock {
        private Instant current;

        MutableClock(Instant initial) {
            this.current = initial;
        }

        void advance(Duration d) {
            this.current = this.current.plus(d);
        }

        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return current; }
    }
}
