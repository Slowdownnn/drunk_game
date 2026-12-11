package com.tipsy.engine.room;

import com.tipsy.engine.common.ErrorCode;
import com.tipsy.engine.common.TipsyException;
import com.tipsy.engine.pipeline.PenaltyPipeline;
import com.tipsy.engine.playlist.PlaylistOrchestrator;
import com.tipsy.engine.storage.MatchArchiveService;
import com.tipsy.engine.storage.PromptLibraryService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class RoomManager {

    private static final Logger log = LoggerFactory.getLogger(RoomManager.class);
    private static final Duration ALL_DISCONNECTED_TTL = Duration.ofMinutes(30);
    private static final Duration INACTIVE_TTL = Duration.ofHours(2);

    private final Clock clock;
    private final GameRegistry gameRegistry;
    private final RoguelikeRegistry roguelikeRegistry;
    private final PlaylistOrchestrator playlistOrchestrator;
    private final PenaltyPipeline penaltyPipeline;
    private final RoomOutboundPort outboundPort;
    private final ScheduledExecutorService scheduler;
    private final PromptLibraryService promptLibraryService;
    private final MatchArchiveService matchArchiveService;

    private final Map<String, RoomActor> rooms = new ConcurrentHashMap<>();
    private final AtomicLong tickCounter = new AtomicLong(0);
    private ScheduledFuture<?> loopFuture;

    public RoomManager(
            Clock clock,
            GameRegistry gameRegistry,
            RoguelikeRegistry roguelikeRegistry,
            PlaylistOrchestrator playlistOrchestrator,
            PenaltyPipeline penaltyPipeline,
            RoomOutboundPort outboundPort,
            ScheduledExecutorService roomTickScheduler,
            PromptLibraryService promptLibraryService,
            MatchArchiveService matchArchiveService
    ) {
        this.clock = clock;
        this.gameRegistry = gameRegistry;
        this.roguelikeRegistry = roguelikeRegistry;
        this.playlistOrchestrator = playlistOrchestrator;
        this.penaltyPipeline = penaltyPipeline;
        this.outboundPort = outboundPort;
        this.scheduler = roomTickScheduler;
        this.promptLibraryService = promptLibraryService;
        this.matchArchiveService = matchArchiveService;
    }

    @PostConstruct
    public void startTickLoop() {
        this.loopFuture = scheduler.scheduleAtFixedRate(this::dispatchTicksAndCleanup, 200, 200, TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    public void stop() {
        if (loopFuture != null) {
            loopFuture.cancel(false);
        }
        rooms.values().forEach(RoomActor::shutdown);
        rooms.clear();
    }

    public RoomActor createRoom() {
        for (int attempt = 0; attempt < 200; attempt++) {
            String code = String.format("%04d", ThreadLocalRandom.current().nextInt(1000, 10000));
            RoomActor candidate = new RoomActor(
                    code,
                    clock,
                    gameRegistry,
                    roguelikeRegistry,
                    playlistOrchestrator,
                    penaltyPipeline,
                    outboundPort,
                    new Random(),
                    promptLibraryService,
                    matchArchiveService
            );
            if (rooms.putIfAbsent(code, candidate) == null) {
                log.info("Created new room: roomCode={}", code);
                return candidate;
            } else {
                candidate.shutdown();
            }
        }
        throw new TipsyException(ErrorCode.INTERNAL_ERROR, "当前房间数量爆满，请稍后再试");
    }

    public Optional<RoomActor> findRoom(String roomCode) {
        if (roomCode == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(rooms.get(roomCode.trim()));
    }

    public RoomActor getRequiredRoom(String roomCode) {
        return findRoom(roomCode).orElseThrow(() -> new TipsyException(ErrorCode.ROOM_NOT_FOUND));
    }

    public int activeRoomCount() {
        return rooms.size();
    }

    private void dispatchTicksAndCleanup() {
        try {
            long cycle = tickCounter.incrementAndGet();
            boolean slowSweep = (cycle % 10 == 0);
            Instant now = clock.instant();

            for (Map.Entry<String, RoomActor> entry : rooms.entrySet()) {
                String code = entry.getKey();
                RoomActor room = entry.getValue();

                if (slowSweep && shouldEvict(room, now)) {
                    if (rooms.remove(code, room)) {
                        log.info("Evicting idle room: roomCode={}", code);
                        room.shutdown();
                    }
                    continue;
                }

                if (room.needsFastTick() || slowSweep) {
                    room.enqueueTick();
                }
            }
        } catch (Exception ex) {
            log.error("Error in RoomManager tick loop", ex);
        }
    }

    private boolean shouldEvict(RoomActor room, Instant now) {
        if (room.currentStatus() == RoomStatus.CLOSED) {
            return true;
        }
        Instant allDisc = room.allDisconnectedSince();
        if (allDisc != null && Duration.between(allDisc, now).compareTo(ALL_DISCONNECTED_TTL) >= 0) {
            return true;
        }
        Instant lastAct = room.lastActiveAt();
        return lastAct != null && Duration.between(lastAct, now).compareTo(INACTIVE_TTL) >= 0;
    }
}
