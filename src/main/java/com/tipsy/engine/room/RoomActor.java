package com.tipsy.engine.room;

import com.tipsy.engine.common.ErrorCode;
import com.tipsy.engine.common.MdcScope;
import com.tipsy.engine.common.TipsyException;
import com.tipsy.engine.pipeline.DrinkPenaltyEvent;
import com.tipsy.engine.pipeline.PenaltyEntry;
import com.tipsy.engine.pipeline.PenaltyPipeline;
import com.tipsy.engine.pipeline.PenaltyPlan;
import com.tipsy.engine.playlist.PlaylistOrchestrator;
import com.tipsy.engine.report.RoomReportTracker;
import com.tipsy.engine.spi.GameContext;
import com.tipsy.engine.spi.GameDescriptor;
import com.tipsy.engine.spi.GameStepResult;
import com.tipsy.engine.spi.HeldItemDto;
import com.tipsy.engine.spi.IntensityLevel;
import com.tipsy.engine.spi.ItemCard;
import com.tipsy.engine.spi.ItemTiming;
import com.tipsy.engine.spi.ModifierHook;
import com.tipsy.engine.spi.PlayerAction;
import com.tipsy.engine.spi.PlayerRef;
import com.tipsy.engine.spi.RoomSnapshot;
import com.tipsy.engine.spi.SideQuest;
import com.tipsy.engine.storage.MatchArchiveService;
import com.tipsy.engine.storage.PromptLibraryService;
import com.tipsy.engine.transport.dto.C2SEnvelope;
import com.tipsy.engine.transport.dto.S2CEnvelope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

/**
 * RoomActor：单线程串行处理房间内全部连接、动作、道具响应窗口、天灾、暗线与结算。
 */
public class RoomActor {

    private static final Logger log = LoggerFactory.getLogger(RoomActor.class);
    public static final int MAX_PLAYERS = 12;
    public static final long DISCONNECT_GRACE_SECONDS = 60;
    public static final long AWAY_IDLE_GRACE_SECONDS = 300;
    public static final long AWAY_IN_GAME_GRACE_SECONDS = 180;
    public static final long PENALTY_WINDOW_SECONDS = 6;
    public static final long QUEST_ACCUSE_COOLDOWN_SECONDS = 45;
    public static final long QUEST_VERIFY_SECONDS = 12;
    private static final Duration HTTP_PRESENCE_TTL = Duration.ofSeconds(6);

    private final String roomCode;
    private final Clock clock;
    private final GameRegistry gameRegistry;
    private final RoguelikeRegistry roguelikeRegistry;
    private final PlaylistOrchestrator playlistOrchestrator;
    private final PenaltyPipeline penaltyPipeline;
    private final RoomOutboundPort outboundPort;
    private final RandomGenerator random;
    private final PromptLibraryService promptLibraryService;
    private final MatchArchiveService matchArchiveService;
    private final ExecutorService mailbox;

    private final AtomicBoolean tickQueued = new AtomicBoolean(false);
    private volatile RoomStatus volatileStatus = RoomStatus.LOBBY;
    private volatile boolean hasActiveQuestVerification = false;
    private volatile long lastBroadcastSnapshotSeq = 0;
    private volatile Instant lastActiveAt;
    private volatile Instant allDisconnectedSince;

    // 以下状态仅在 mailbox 单线程内读写
    private RoomStatus status = RoomStatus.LOBBY;
    private long seq = 0;
    private int phaseVersion = 1;
    private int roundNumber = 0;
    private int nextSeatNumber = 1;

    private final Map<String, RoomPlayer> playersById = new LinkedHashMap<>();
    private final Map<String, RoomPlayer> playersByToken = new LinkedHashMap<>();
    private final Map<String, RoomPlayer> playersBySession = new LinkedHashMap<>();
    private final Set<String> displaySessions = new LinkedHashSet<>();

    private final RoomReportTracker reportTracker = new RoomReportTracker();
    private final RoomQuestionDeck questionDeck;

    // 串烧与肉鸽组合状态
    private boolean playlistEnabled = false;
    private IntensityLevel playlistIntensity = IntensityLevel.WILD;
    private boolean modifiersEnabled = true;
    private boolean autoQuestsEnabled = false;
    private final List<String> recentGameIds = new ArrayList<>();
    private String lastPaceTag = null;

    private ActiveModifierRuntime activeModifier = null;
    private String previousModifierId = null;
    private double currentRoundBonusUnits = 0.0;
    private String currentRoundBonusLabel = null;
    private QuestVerificationRuntime activeQuestVerification = null;

    // 局内与惩罚响应窗口状态
    private GameRegistry.RegisteredGame currentGame;
    private GameContext currentGameContext;
    private Object currentGameState;
    private Instant nextGameTickAt;

    private PenaltyPlan pendingPenaltyPlan;
    private Set<String> pendingWindowResponders = new LinkedHashSet<>();
    private Instant penaltyWindowDeadline;
    private String pendingSummaryTitle;

    private String lastSummaryTitle;
    private PenaltyPlan lastPenaltyPlan;
    private S2CEnvelope capturedHttpReply = null;
    private int lastArchivedCompletedRounds = -1;

    public RoomActor(
            String roomCode,
            Clock clock,
            GameRegistry gameRegistry,
            PenaltyPipeline penaltyPipeline,
            RoomOutboundPort outboundPort
    ) {
        this(roomCode, clock, gameRegistry, RoguelikeRegistry.empty(), new PlaylistOrchestrator(),
                penaltyPipeline, outboundPort, new Random(), null, null);
    }

    public RoomActor(
            String roomCode,
            Clock clock,
            GameRegistry gameRegistry,
            RoguelikeRegistry roguelikeRegistry,
            PlaylistOrchestrator playlistOrchestrator,
            PenaltyPipeline penaltyPipeline,
            RoomOutboundPort outboundPort,
            RandomGenerator random
    ) {
        this(roomCode, clock, gameRegistry, roguelikeRegistry, playlistOrchestrator,
                penaltyPipeline, outboundPort, random, null, null);
    }

    public RoomActor(
            String roomCode,
            Clock clock,
            GameRegistry gameRegistry,
            RoguelikeRegistry roguelikeRegistry,
            PlaylistOrchestrator playlistOrchestrator,
            PenaltyPipeline penaltyPipeline,
            RoomOutboundPort outboundPort,
            RandomGenerator random,
            PromptLibraryService promptLibraryService,
            MatchArchiveService matchArchiveService
    ) {
        this.roomCode = Objects.requireNonNull(roomCode);
        this.clock = Objects.requireNonNull(clock);
        this.gameRegistry = Objects.requireNonNull(gameRegistry);
        this.roguelikeRegistry = Objects.requireNonNull(roguelikeRegistry);
        this.playlistOrchestrator = Objects.requireNonNull(playlistOrchestrator);
        this.penaltyPipeline = Objects.requireNonNull(penaltyPipeline);
        this.outboundPort = Objects.requireNonNull(outboundPort);
        this.random = Objects.requireNonNull(random);
        this.promptLibraryService = promptLibraryService;
        this.matchArchiveService = matchArchiveService;
        this.questionDeck = new RoomQuestionDeck(this.random, promptLibraryService);
        Instant now = clock.instant();
        this.lastActiveAt = now;
        this.allDisconnectedSince = now;
        this.mailbox = Executors.newSingleThreadExecutor(
                Thread.ofVirtual().name("room-" + roomCode + "-", 0).factory()
        );
    }

    public String roomCode() {
        return roomCode;
    }

    public RoomStatus currentStatus() {
        return volatileStatus;
    }

    public boolean needsFastTick() {
        return volatileStatus == RoomStatus.IN_GAME
                || volatileStatus == RoomStatus.PENALTY_WINDOW
                || hasActiveQuestVerification;
    }

    public long currentSnapshotSeq() {
        return lastBroadcastSnapshotSeq;
    }

    public CompletableFuture<S2CEnvelope> fetchSnapshotForHttp(String playerToken, ClientRole role) {
        if (volatileStatus == RoomStatus.CLOSED) {
            return CompletableFuture.failedFuture(new TipsyException(ErrorCode.ROOM_NOT_FOUND));
        }
        CompletableFuture<S2CEnvelope> future = new CompletableFuture<>();
        try {
            mailbox.execute(() -> {
                try {
                    if (status == RoomStatus.CLOSED) {
                        throw new TipsyException(ErrorCode.ROOM_NOT_FOUND);
                    }
                    Instant now = clock.instant();
                    touchActivity(now);

                    RoomPlayer httpPlayer = null;
                    if (role != ClientRole.DISPLAY) {
                        if (playerToken == null || playerToken.isBlank()) {
                            throw new TipsyException(ErrorCode.INVALID_TOKEN);
                        }
                        httpPlayer = playersByToken.get(playerToken);
                        if (httpPlayer == null) {
                            throw new TipsyException(ErrorCode.INVALID_TOKEN);
                        }
                        markHttpPresence(httpPlayer, now);
                    }

                    SharedSnapshotContext shared = buildSharedSnapshotContext();
                    long snapSeq = Math.max(1L, lastBroadcastSnapshotSeq);

                    if (role == ClientRole.DISPLAY) {
                        future.complete(new S2CEnvelope(
                                "STATE_SNAPSHOT", null, snapSeq, phaseVersion, now.toEpochMilli(),
                                buildDisplaySnapshotPayload(shared)
                        ));
                        return;
                    }

                    future.complete(new S2CEnvelope(
                            "STATE_SNAPSHOT", null, snapSeq, phaseVersion, now.toEpochMilli(),
                            buildPlayerSnapshotPayload(httpPlayer, shared)
                    ));
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                }
            });
        } catch (RejectedExecutionException ex) {
            // 房间正在关闭（mailbox 已 shutdown），对调用方表现为房间不存在
            future.completeExceptionally(new TipsyException(ErrorCode.ROOM_NOT_FOUND));
        }
        return future;
    }

    /**
     * HTTP 轮询的轻量在线心跳：/sync 走 204 快速路径时不会构建快照，
     * 但仍需刷新 httpPresenceUntil，否则手机回落 HTTP 轮询后会周期性被误判离线。
     */
    public void touchHttpPresence(String playerToken, ClientRole role) {
        if (volatileStatus == RoomStatus.CLOSED
                || role == ClientRole.DISPLAY
                || playerToken == null || playerToken.isBlank()) {
            return;
        }
        try {
            mailbox.execute(() -> {
                try {
                    if (status == RoomStatus.CLOSED) {
                        return;
                    }
                    RoomPlayer player = playersByToken.get(playerToken);
                    if (player != null) {
                        markHttpPresence(player, clock.instant());
                    }
                } catch (Throwable ignored) {
                }
            });
        } catch (RejectedExecutionException ignored) {
            // 房间正在关闭
        }
    }

    /** HTTP 活跃即在线：缓解 WebSocket 在弱网/手机省电下被断开后“页面还在却显示离线”，同时支持切回前台立即恢复 ONLINE。 */
    private void markHttpPresence(RoomPlayer player, Instant now) {
        if (player.touchHttpPresence(now, HTTP_PRESENCE_TTL)) {
            allDisconnectedSince = null;
            if (playersById.values().stream().noneMatch(RoomPlayer::isHost)) {
                player.setHost(true);
            }
            notifyGamePresenceAndBroadcast(player, true, null, now);
        }
    }

    public CompletableFuture<S2CEnvelope> dispatchHttpEnvelope(String playerToken, C2SEnvelope env) {
        if (volatileStatus == RoomStatus.CLOSED) {
            return CompletableFuture.failedFuture(new TipsyException(ErrorCode.ROOM_NOT_FOUND));
        }
        CompletableFuture<S2CEnvelope> future = new CompletableFuture<>();
        try {
            mailbox.execute(() -> {
            try {
                if (status == RoomStatus.CLOSED) {
                    throw new TipsyException(ErrorCode.ROOM_NOT_FOUND);
                }
                Instant now = clock.instant();
                touchActivity(now);

                if (playerToken == null || playerToken.isBlank()) {
                    throw new TipsyException(ErrorCode.INVALID_TOKEN);
                }
                RoomPlayer player = playersByToken.get(playerToken);
                if (player == null) {
                    throw new TipsyException(ErrorCode.INVALID_TOKEN);
                }
                markHttpPresence(player, now);

                String type = env.type() == null ? "" : env.type().trim().toUpperCase();
                String httpSid = "HTTP:" + player.playerId();
                RoomCommand cmd = switch (type) {
                    case "ROOM_COMMAND" -> new RoomCommand.HostCommand(
                            httpSid, env.reqId(), env.payloadString("command"), env.safePayload()
                    );
                    case "GAME_ACTION" -> new RoomCommand.GameActionCommand(
                            httpSid, env.reqId(), env.phaseVersion(), env.payloadString("actionType"), env.safePayload()
                    );
                    case "USE_ITEM" -> {
                        boolean skip = Boolean.parseBoolean(String.valueOf(env.safePayload().getOrDefault("skip", false)));
                        yield new RoomCommand.UseItemCommand(
                                httpSid, env.reqId(), env.phaseVersion(),
                                env.payloadString("itemInstanceId"), env.payloadString("targetPlayerId"), skip
                        );
                    }
                    case "REPORT_QUEST" -> {
                        Object rawApprove = env.safePayload().get("approve");
                        Boolean approve = rawApprove == null ? null : Boolean.parseBoolean(String.valueOf(rawApprove));
                        yield new RoomCommand.QuestCommand(
                                httpSid, env.reqId(), env.payloadString("action"), env.payloadString("targetPlayerId"), approve
                        );
                    }
                    case "SUBMIT_PROMPT" -> {
                        boolean persist = Boolean.parseBoolean(String.valueOf(env.safePayload().getOrDefault("persist", false)));
                        yield new RoomCommand.SubmitPromptCommand(
                                httpSid, env.reqId(), env.payloadString("category"), env.payloadString("text"), persist
                        );
                    }
                    case "RENAME" -> new RoomCommand.RenameCommand(
                            httpSid, env.reqId(), env.payloadString("nickname")
                    );
                    default -> throw new TipsyException(ErrorCode.BAD_PROTOCOL, "不支持的 HTTP 动作类型: " + type);
                };

                playersBySession.put(httpSid, player);
                this.capturedHttpReply = null;
                try {
                    processInternal(cmd);
                } finally {
                    playersBySession.remove(httpSid);
                }

                if (this.capturedHttpReply != null) {
                    S2CEnvelope err = this.capturedHttpReply;
                    this.capturedHttpReply = null;
                    future.complete(err);
                    return;
                }

                SharedSnapshotContext shared = buildSharedSnapshotContext();
                future.complete(new S2CEnvelope(
                        "STATE_SNAPSHOT", env.reqId(), Math.max(1L, lastBroadcastSnapshotSeq),
                        phaseVersion, now.toEpochMilli(), buildPlayerSnapshotPayload(player, shared)
                ));
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                }
            });
        } catch (RejectedExecutionException ex) {
            // 房间正在关闭（mailbox 已 shutdown），对调用方表现为房间不存在
            future.completeExceptionally(new TipsyException(ErrorCode.ROOM_NOT_FOUND));
        }
        return future;
    }

    public Instant lastActiveAt() {
        return lastActiveAt;
    }

    public Instant allDisconnectedSince() {
        return allDisconnectedSince;
    }

    public void enqueueTick() {
        if (volatileStatus == RoomStatus.CLOSED) {
            return;
        }
        if (tickQueued.compareAndSet(false, true)) {
            try {
                mailbox.execute(() -> {
                    try {
                        processInternal(new RoomCommand.TickCommand());
                    } finally {
                        tickQueued.set(false);
                    }
                });
            } catch (RejectedExecutionException ex) {
                tickQueued.set(false);
            }
        }
    }

    public CompletableFuture<Void> submit(RoomCommand command) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        if (volatileStatus == RoomStatus.CLOSED && !(command instanceof RoomCommand.CloseRoomCommand)) {
            future.complete(null);
            return future;
        }
        try {
            mailbox.execute(() -> {
                try {
                    processInternal(command);
                    future.complete(null);
                } catch (Throwable t) {
                    log.error("Unexpected error in RoomActor mailbox", t);
                    future.completeExceptionally(t);
                }
            });
        } catch (RejectedExecutionException ex) {
            if (command instanceof RoomCommand.CloseRoomCommand) {
                future.complete(null);
            } else {
                future.completeExceptionally(new TipsyException(ErrorCode.ROOM_NOT_FOUND));
            }
        }
        return future;
    }

    public CompletableFuture<MatchArchiveService.ArchiveSummaryDto> archiveCurrentReport() {
        if (matchArchiveService == null) {
            return CompletableFuture.failedFuture(new TipsyException(ErrorCode.INTERNAL_ERROR, "战报归档服务未启用"));
        }
        if (volatileStatus == RoomStatus.CLOSED) {
            return CompletableFuture.failedFuture(new TipsyException(ErrorCode.ROOM_NOT_FOUND));
        }
        CompletableFuture<MatchArchiveService.ArchiveSummaryDto> future = new CompletableFuture<>();
        try {
            mailbox.execute(() -> {
                try {
                    if (status == RoomStatus.CLOSED) {
                        throw new TipsyException(ErrorCode.ROOM_NOT_FOUND);
                    }
                    Instant now = clock.instant();
                    RoomReportTracker.ReportView report = reportTracker.toView();
                    MatchArchiveService.ArchiveSummaryDto saved = matchArchiveService.archiveReport(roomCode, report, now);
                    lastArchivedCompletedRounds = report.completedRounds();
                    future.complete(saved);
                } catch (Throwable t) {
                    future.completeExceptionally(t);
                }
            });
        } catch (RejectedExecutionException ex) {
            future.completeExceptionally(new TipsyException(ErrorCode.ROOM_NOT_FOUND));
        }
        return future;
    }

    public void shutdown() {
        // 先对外宣告 CLOSED，堵住 shutdown 与并发请求之间的 TOCTOU 窗口
        volatileStatus = RoomStatus.CLOSED;
        try {
            submit(new RoomCommand.CloseRoomCommand("房间超时已自动归档关闭"));
        } catch (Exception ignored) {
        }
        mailbox.shutdown();
    }

    private void processInternal(RoomCommand command) {
        String actorId = resolveActorId(command);
        String activeGameId = currentGame != null ? currentGame.descriptor().id() : "NONE";
        try (var ignored = MdcScope.of(roomCode, actorId, activeGameId)) {
            Instant now = clock.instant();
            switch (command) {
                case RoomCommand.JoinCommand cmd -> handleJoin(cmd, now);
                case RoomCommand.ReconnectCommand cmd -> handleReconnect(cmd, now);
                case RoomCommand.AwayCommand cmd -> handleAway(cmd, now);
                case RoomCommand.DisconnectCommand cmd -> handleDisconnect(cmd, now);
                case RoomCommand.HostCommand cmd -> handleHostCommand(cmd, now);
                case RoomCommand.GameActionCommand cmd -> handleGameAction(cmd, now);
                case RoomCommand.UseItemCommand cmd -> handleUseItem(cmd, now);
                case RoomCommand.QuestCommand cmd -> handleQuestCommand(cmd, now);
                case RoomCommand.SubmitPromptCommand cmd -> handleSubmitPrompt(cmd, now);
                case RoomCommand.RenameCommand cmd -> handleRename(cmd, now);
                case RoomCommand.SyncCommand cmd -> handleSync(cmd, now);
                case RoomCommand.TickCommand ignoredTick -> handleTick(now);
                case RoomCommand.CloseRoomCommand cmd -> handleClose(cmd, now);
            }
        }
    }

    private String resolveActorId(RoomCommand command) {
        return switch (command) {
            case RoomCommand.JoinCommand c -> "JOIN:" + c.sessionId();
            case RoomCommand.ReconnectCommand c -> "RECONNECT:" + c.sessionId();
            case RoomCommand.AwayCommand c -> c.sessionId() != null
                    ? playerIdOrSession(c.sessionId(), "AWAY:")
                    : "AWAY_BEACON";
            case RoomCommand.DisconnectCommand c -> playerIdOrSession(c.sessionId(), "DISPLAY:");
            case RoomCommand.HostCommand c -> playerIdOrSession(c.sessionId(), "UNKNOWN:");
            case RoomCommand.GameActionCommand c -> playerIdOrSession(c.sessionId(), "UNKNOWN:");
            case RoomCommand.UseItemCommand c -> playerIdOrSession(c.sessionId(), "UNKNOWN:");
            case RoomCommand.QuestCommand c -> playerIdOrSession(c.sessionId(), "UNKNOWN:");
            case RoomCommand.SubmitPromptCommand c -> playerIdOrSession(c.sessionId(), "UNKNOWN:");
            case RoomCommand.RenameCommand c -> playerIdOrSession(c.sessionId(), "UNKNOWN:");
            case RoomCommand.SyncCommand c -> playerIdOrSession(c.sessionId(), "SYNC:");
            case RoomCommand.TickCommand ignored -> "SYSTEM";
            case RoomCommand.CloseRoomCommand ignored -> "SYSTEM";
        };
    }

    private String playerIdOrSession(String sessionId, String fallbackPrefix) {
        RoomPlayer p = playersBySession.get(sessionId);
        return p != null ? p.playerId() : fallbackPrefix + sessionId;
    }

    private void handleJoin(RoomCommand.JoinCommand cmd, Instant now) {
        touchActivity(now);
        try {
            if (cmd.role() == ClientRole.DISPLAY) {
                // 同一连接从玩家切到公屏视角：先解绑会话上的玩家身份，避免原玩家永远在线
                RoomPlayer previous = playersBySession.remove(cmd.sessionId());
                if (previous != null) {
                    previous.markDisconnected(now);
                    updateAllDisconnectedMarker(now);
                }
                displaySessions.add(cmd.sessionId());
                allDisconnectedSince = null;
                log.info("Display screen connected: session={}", cmd.sessionId());
                sendToSession(cmd.sessionId(), "JOIN_ACK", cmd.reqId(), new JoinAckPayload(
                        roomCode, ClientRole.DISPLAY.name(), null, null, "桌面荷官公屏", false
                ), now);
                broadcastSnapshots(cmd.reqId(), now);
                return;
            }

            String cleanNick = cmd.nickname() == null ? "" : cmd.nickname().trim();
            if (cleanNick.isEmpty() || cleanNick.length() > 12) {
                throw new TipsyException(ErrorCode.INVALID_NICKNAME);
            }
            if (playersById.size() >= MAX_PLAYERS) {
                throw new TipsyException(ErrorCode.ROOM_FULL);
            }

            RoomPlayer existingOnSession = playersBySession.remove(cmd.sessionId());
            if (existingOnSession != null) {
                existingOnSession.markDisconnected(now);
            }

            int seat = nextSeatNumber++;
            String playerId = "p" + seat;
            String token = UUID.randomUUID().toString().replace("-", "");
            boolean shouldBeHost = playersById.values().stream().noneMatch(RoomPlayer::isHost);

            RoomPlayer player = new RoomPlayer(playerId, token, seat, cleanNick, shouldBeHost, cmd.sessionId());
            playersById.put(playerId, player);
            playersByToken.put(token, player);
            playersBySession.put(cmd.sessionId(), player);
            reportTracker.ensurePlayer(playerId, cleanNick);
            allDisconnectedSince = null;

            log.info("Player joined: id={}, nick={}, seat={}, host={}", playerId, cleanNick, seat, shouldBeHost);

            sendToSession(cmd.sessionId(), "JOIN_ACK", cmd.reqId(), new JoinAckPayload(
                    roomCode, ClientRole.PLAYER.name(), playerId, token, cleanNick, player.isHost()
            ), now);

            String joinToast = status == RoomStatus.IN_GAME
                    ? cleanNick + " 已入座围观，下局自动上桌"
                    : cleanNick + " 已加入房间";
            broadcastToast(joinToast, "INFO", now);
            broadcastSnapshots(cmd.reqId(), now);
        } catch (TipsyException ex) {
            sendError(cmd.sessionId(), cmd.reqId(), ex.errorCode(), ex.getMessage(), now);
        }
    }

    private void handleReconnect(RoomCommand.ReconnectCommand cmd, Instant now) {
        touchActivity(now);
        try {
            if (cmd.role() == ClientRole.DISPLAY) {
                // 同一连接从玩家切到公屏视角：先解绑会话上的玩家身份，避免原玩家永远在线
                RoomPlayer previous = playersBySession.remove(cmd.sessionId());
                if (previous != null) {
                    previous.markDisconnected(now);
                    updateAllDisconnectedMarker(now);
                }
                displaySessions.add(cmd.sessionId());
                allDisconnectedSince = null;
                sendToSession(cmd.sessionId(), "JOIN_ACK", cmd.reqId(), new JoinAckPayload(
                        roomCode, ClientRole.DISPLAY.name(), null, null, "桌面荷官公屏", false
                ), now);
                broadcastSnapshots(cmd.reqId(), now);
                return;
            }

            if (cmd.playerToken() == null || cmd.playerToken().isBlank()) {
                throw new TipsyException(ErrorCode.INVALID_TOKEN);
            }
            RoomPlayer player = playersByToken.get(cmd.playerToken());
            if (player == null) {
                throw new TipsyException(ErrorCode.INVALID_TOKEN);
            }

            String oldSession = player.sessionId();
            if (oldSession != null && !oldSession.equals(cmd.sessionId())) {
                playersBySession.remove(oldSession);
                outboundPort.onSessionReplaced(oldSession);
            }

            boolean becameActivelyOnline = player.markConnected(cmd.sessionId());
            playersBySession.put(cmd.sessionId(), player);
            allDisconnectedSince = null;

            boolean gainedHost = false;
            if (playersById.values().stream().noneMatch(RoomPlayer::isHost)) {
                player.setHost(true);
                gainedHost = true;
            }

            log.info("Player reconnected: id={}, nick={}, seat={}", player.playerId(), player.nickname(), player.seatNumber());

            sendToSession(cmd.sessionId(), "JOIN_ACK", cmd.reqId(), new JoinAckPayload(
                    roomCode, ClientRole.PLAYER.name(), player.playerId(), player.playerToken(), player.nickname(), player.isHost()
            ), now);
            if (becameActivelyOnline) {
                notifyGamePresenceAndBroadcast(player, true, cmd.reqId(), now);
            } else if (gainedHost) {
                broadcastSnapshots(cmd.reqId(), now);
            } else {
                // 前序 HTTP /sync 已将玩家恢复为 ONLINE 并向全房广播过，此处仅向新 WS 会话补发当前快照，避免全房重复广播
                SharedSnapshotContext shared = buildSharedSnapshotContext();
                long snapSeq = Math.max(1L, lastBroadcastSnapshotSeq);
                outboundPort.sendToSession(cmd.sessionId(), new S2CEnvelope(
                        "STATE_SNAPSHOT", cmd.reqId(), snapSeq, phaseVersion, now.toEpochMilli(),
                        buildPlayerSnapshotPayload(player, shared)
                ));
            }
        } catch (TipsyException ex) {
            sendError(cmd.sessionId(), cmd.reqId(), ex.errorCode(), ex.getMessage(), now);
        }
    }

    private void handleAway(RoomCommand.AwayCommand cmd, Instant now) {
        if (cmd.sessionId() != null) {
            if (displaySessions.remove(cmd.sessionId())) {
                updateAllDisconnectedMarker(now);
                broadcastSnapshots(null, now);
                return;
            }
            RoomPlayer player = playersBySession.remove(cmd.sessionId());
            if (player == null) {
                return;
            }
            boolean wasActivelyOnline = player.markAway(now);
            log.info("Player temporarily away: id={}, nick={}", player.playerId(), player.nickname());
            onPlayerBecameInactive(player, wasActivelyOnline, now);
            return;
        }
        if (cmd.playerToken() != null && !cmd.playerToken().isBlank()) {
            RoomPlayer player = playersByToken.get(cmd.playerToken());
            if (player == null || player.hasActiveWsSession()) {
                return;
            }
            boolean wasActivelyOnline = player.markAway(now);
            if (wasActivelyOnline) {
                log.info("Player temporarily away via HTTP beacon: id={}, nick={}", player.playerId(), player.nickname());
                onPlayerBecameInactive(player, true, now);
            }
        }
    }

    private void handleDisconnect(RoomCommand.DisconnectCommand cmd, Instant now) {
        if (displaySessions.remove(cmd.sessionId())) {
            updateAllDisconnectedMarker(now);
            broadcastSnapshots(null, now);
            return;
        }
        RoomPlayer player = playersBySession.remove(cmd.sessionId());
        if (player == null) {
            return;
        }
        boolean wasActivelyOnline = player.markDisconnected(now);
        log.info("Player disconnected (entering {}s grace period): id={}, nick={}",
                DISCONNECT_GRACE_SECONDS, player.playerId(), player.nickname());
        onPlayerBecameInactive(player, wasActivelyOnline, now);
    }

    private void notifyGamePresenceAndBroadcast(RoomPlayer player, boolean activelyOnline, String reqId, Instant now) {
        if (status == RoomStatus.IN_GAME && currentGame != null) {
            try {
                GameStepResult<Object> res = currentGame.engine()
                        .onPlayerPresenceChanged(currentGameState, currentGameContext, player.playerId(), activelyOnline, now);
                if (res.stateChanged() || res.finished()) {
                    applyGameStepResult(res, reqId, now);
                    return;
                }
                if (res.nextTickAt() != null) {
                    this.nextGameTickAt = res.nextTickAt();
                }
            } catch (TipsyException ignored) {
            } catch (Exception pluginEx) {
                recoverFromPluginFailure(pluginEx, now);
                return;
            }
        }
        broadcastSnapshots(reqId, now);
    }

    private void onPlayerBecameInactive(RoomPlayer player, boolean wasActivelyOnline, Instant now) {
        updateAllDisconnectedMarker(now);
        boolean broadcasted = false;

        // 暗线核验中：暂离/掉线且未表态的玩家不再计入阻塞核验人数
        if (activeQuestVerification != null
                && !activeQuestVerification.votes().containsKey(player.playerId())
                && activeQuestVerification.eligibleVoterIds().remove(player.playerId())) {
            if (activeQuestVerification.votes().size() >= activeQuestVerification.eligibleVoterIds().size()) {
                resolveQuestVerification(null, now);
                broadcasted = true;
            }
        }

        // 改命窗口中：暂离/掉线响应者不再阻塞窗口落锤
        if (status == RoomStatus.PENALTY_WINDOW && pendingPenaltyPlan != null) {
            if (pendingWindowResponders.remove(player.playerId()) && pendingWindowResponders.isEmpty()) {
                commitFinalizedPenalty(pendingPenaltyPlan, pendingSummaryTitle, null, now);
                return;
            }
        }

        // 对局进行中：通知小游戏（例如轮到该玩家时启动 20s 自动跳过，或投票游戏免等）
        if (status == RoomStatus.IN_GAME && currentGame != null && wasActivelyOnline) {
            try {
                GameStepResult<Object> res = currentGame.engine()
                        .onPlayerPresenceChanged(currentGameState, currentGameContext, player.playerId(), false, now);
                if (res.stateChanged() || res.finished()) {
                    applyGameStepResult(res, null, now);
                    return;
                }
                if (res.nextTickAt() != null) {
                    this.nextGameTickAt = res.nextTickAt();
                }
            } catch (TipsyException ignored) {
            } catch (Exception pluginEx) {
                recoverFromPluginFailure(pluginEx, now);
                return;
            }
        }

        if (!broadcasted) {
            broadcastSnapshots(null, now);
        }
    }

    private void handleHostCommand(RoomCommand.HostCommand cmd, Instant now) {
        touchActivity(now);
        try {
            RoomPlayer caller = requirePlayer(cmd.sessionId());
            if (!caller.recordReqIdIfNew(cmd.reqId())) {
                return;
            }
            if (!caller.isHost()) {
                throw new TipsyException(ErrorCode.HOST_ONLY);
            }

            String action = cmd.command() == null ? "" : cmd.command().trim().toUpperCase();
            Map<String, Object> params = cmd.params() == null ? Map.of() : cmd.params();

            switch (action) {
                case "START_GAME" -> {
                    String gameId = params.get("gameId") != null ? String.valueOf(params.get("gameId")) : null;
                    @SuppressWarnings("unchecked")
                    Map<String, Object> options = params.get("options") instanceof Map<?, ?> m
                            ? (Map<String, Object>) m : Map.of();
                    startSpecificGame(gameId, options, cmd.reqId(), now);
                }
                case "RANDOM_GAME" -> startNextPlaylistOrRandomGame(cmd.reqId(), now);
                case "START_PLAYLIST" -> {
                    // 先完成全部校验再改房间状态/发卡，避免校验失败时留下已改的串烧开关和白嫖的道具卡
                    List<PlayerRef> active = onlinePlayerRefs();
                    if (active.size() < 2) {
                        throw new TipsyException(ErrorCode.PLAYER_COUNT_MISMATCH, "至少 2 名在线玩家才能开启串烧模式");
                    }
                    GameDescriptor nextGame = playlistOrchestrator.selectNextGame(
                            gameRegistry.listDescriptors(),
                            active.size(),
                            playlistIntensity,
                            recentGameIds,
                            lastPaceTag,
                            random
                    );
                    if (active.size() < nextGame.minPlayers() || active.size() > nextGame.maxPlayers()) {
                        throw new TipsyException(
                                ErrorCode.PLAYER_COUNT_MISMATCH,
                                String.format("《%s》需要 %d~%d 名在线玩家（当前 %d 人在线）",
                                        nextGame.name(), nextGame.minPlayers(), nextGame.maxPlayers(), active.size())
                        );
                    }
                    this.playlistEnabled = true;
                    this.playlistIntensity = parseIntensity(params.get("intensity"), IntensityLevel.WILD);
                    if (params.containsKey("modifiersEnabled")) {
                        this.modifiersEnabled = Boolean.parseBoolean(String.valueOf(params.get("modifiersEnabled")));
                    }
                    if (params.containsKey("autoQuests")) {
                        this.autoQuestsEnabled = Boolean.parseBoolean(String.valueOf(params.get("autoQuests")));
                    }
                    // 串烧开局福利：空手在座玩家各发 1 张初始道具卡
                    for (RoomPlayer p : playersById.values()) {
                        if (p.isSeated() && p.heldItemCount() == 0) {
                            roguelikeRegistry.drawRandomItem(random).ifPresent(p::grantItemIfCapacity);
                        }
                    }
                    if (autoQuestsEnabled) {
                        assignSideQuestsToOnlinePlayers(false, now);
                    }
                    broadcastToast("串烧模式已开启，每位玩家已获发初始手牌", "INFO", now);
                    startSpecificGame(nextGame.id(), Map.of(), cmd.reqId(), now);
                }
                case "NEXT_PLAYLIST_GAME" -> startNextPlaylistOrRandomGame(cmd.reqId(), now);
                case "SET_ROGUELIKE_CONFIG" -> {
                    if (params.containsKey("modifiersEnabled")) {
                        this.modifiersEnabled = Boolean.parseBoolean(String.valueOf(params.get("modifiersEnabled")));
                        if (!this.modifiersEnabled) {
                            this.activeModifier = null;
                        }
                    }
                    if (params.containsKey("intensity")) {
                        this.playlistIntensity = parseIntensity(params.get("intensity"), this.playlistIntensity);
                    }
                    if (params.containsKey("autoQuests")) {
                        this.autoQuestsEnabled = Boolean.parseBoolean(String.valueOf(params.get("autoQuests")));
                    }
                    broadcastSnapshots(cmd.reqId(), now);
                }
                case "ROLL_MODIFIER" -> {
                    this.modifiersEnabled = true;
                    rollAndActivateModifier(now);
                    broadcastSnapshots(cmd.reqId(), now);
                }
                case "CLEAR_MODIFIER" -> {
                    this.activeModifier = null;
                    broadcastToast("已清除当前全局天灾", "INFO", now);
                    broadcastSnapshots(cmd.reqId(), now);
                }
                case "ASSIGN_QUESTS" -> {
                    assignSideQuestsToOnlinePlayers(true, now);
                    broadcastSnapshots(cmd.reqId(), now);
                }
                case "GRANT_CARD" -> {
                    // 便于测试或房主手动派发指定/随机道具卡
                    String targetId = params.get("targetPlayerId") != null
                            ? String.valueOf(params.get("targetPlayerId")) : caller.playerId();
                    String cardId = params.get("cardId") != null ? String.valueOf(params.get("cardId")) : null;
                    RoomPlayer target = playersById.get(targetId);
                    if (target == null) {
                        throw new TipsyException(ErrorCode.INVALID_TARGET);
                    }
                    ItemCard card = cardId != null
                            ? roguelikeRegistry.getRequiredItem(cardId)
                            : roguelikeRegistry.drawRandomItem(random).orElseThrow(() -> new TipsyException(ErrorCode.ITEM_NOT_FOUND));
                    target.grantItemIfCapacity(card);
                    broadcastSnapshots(cmd.reqId(), now);
                }
                case "BACK_TO_LOBBY", "SKIP_GAME" -> {
                    this.playlistEnabled = false;
                    setStatus(RoomStatus.LOBBY);
                    currentGame = null;
                    currentGameState = null;
                    currentGameContext = null;
                    nextGameTickAt = null;
                    pendingPenaltyPlan = null;
                    pendingWindowResponders.clear();
                    penaltyWindowDeadline = null;
                    phaseVersion++;
                    broadcastToast("已返回大厅", "INFO", now);
                    broadcastSnapshots(cmd.reqId(), now);
                }
                case "KICK_PLAYER" -> {
                    String targetId = params.get("targetPlayerId") != null ? String.valueOf(params.get("targetPlayerId")) : null;
                    kickPlayer(caller, targetId, cmd.reqId(), now);
                }
                case "TRANSFER_HOST" -> {
                    String targetId = params.get("targetPlayerId") != null ? String.valueOf(params.get("targetPlayerId")) : null;
                    transferHost(caller, targetId, cmd.reqId(), now);
                }
                case "SKIP_CURRENT_TURN" -> {
                    if (status != RoomStatus.IN_GAME || currentGame == null || currentGameState == null) {
                        throw new TipsyException(ErrorCode.INVALID_STAGE, "当前不在游戏进行阶段");
                    }
                    if (!currentGame.engine().supportsSkipTurn()) {
                        throw new TipsyException(ErrorCode.INVALID_STAGE, "当前游戏不支持跳过当前人");
                    }
                    try {
                        GameStepResult<Object> res = currentGame.engine()
                                .onHostSkipTurn(currentGameState, currentGameContext, now);
                        applyGameStepResult(res, cmd.reqId(), now);
                    } catch (TipsyException bizEx) {
                        throw bizEx;
                    } catch (Exception pluginEx) {
                        recoverFromPluginFailure(pluginEx, now);
                    }
                }
                case "REROLL_PROMPT" -> {
                    if (status != RoomStatus.IN_GAME || currentGame == null || currentGameState == null) {
                        throw new TipsyException(ErrorCode.INVALID_STAGE, "当前不在游戏进行阶段");
                    }
                    if (!currentGame.engine().supportsRerollPrompt()) {
                        throw new TipsyException(ErrorCode.INVALID_STAGE, "当前游戏不支持换一题");
                    }
                    try {
                        GameStepResult<Object> res = currentGame.engine()
                                .onHostRerollPrompt(currentGameState, currentGameContext, now);
                        if (res.stateChanged()) {
                            // 递增 phaseVersion 防止玩家针对旧题的在途点击误投到新题
                            this.phaseVersion++;
                        }
                        applyGameStepResult(res, cmd.reqId(), now);
                    } catch (TipsyException bizEx) {
                        throw bizEx;
                    } catch (Exception pluginEx) {
                        recoverFromPluginFailure(pluginEx, now);
                    }
                }
                case "ADVANCE_PHASE" -> {
                    if (status != RoomStatus.IN_GAME || currentGame == null || currentGameState == null) {
                        throw new TipsyException(ErrorCode.INVALID_STAGE, "当前不在游戏进行阶段");
                    }
                    if (!currentGame.engine().supportsAdvancePhase(currentGameState)) {
                        throw new TipsyException(ErrorCode.INVALID_STAGE, "当前阶段不支持提前推进");
                    }
                    try {
                        GameStepResult<Object> res = currentGame.engine()
                                .onHostAdvancePhase(currentGameState, currentGameContext, now);
                        if (res.stateChanged()) {
                            this.phaseVersion++;
                        }
                        applyGameStepResult(res, cmd.reqId(), now);
                    } catch (TipsyException bizEx) {
                        throw bizEx;
                    } catch (Exception pluginEx) {
                        recoverFromPluginFailure(pluginEx, now);
                    }
                }
                case "SET_PROMPT_PACK" -> {
                    String packCode = params.get("packCode") != null ? String.valueOf(params.get("packCode")) : null;
                    String active = questionDeck.setPackCode(packCode);
                    String packName = promptLibraryService != null
                            ? promptLibraryService.listPacks().stream()
                                    .filter(p -> p.code().equals(active))
                                    .map(PromptLibraryService.PromptPackMeta::name)
                                    .findFirst().orElse(active)
                            : active;
                    broadcastToast("主题题包已切换为【" + packName + "】", "INFO", now);
                    broadcastSnapshots(cmd.reqId(), now);
                }
                case "RESET_STATS" -> {
                    reportTracker.reset();
                    lastArchivedCompletedRounds = -1;
                    playersById.values().forEach(p -> reportTracker.ensurePlayer(p.playerId(), p.nickname()));
                    broadcastToast("酒量记账已清零", "INFO", now);
                    broadcastSnapshots(cmd.reqId(), now);
                }
                case "SHOW_AWARDS" -> {
                    RoomReportTracker.ReportView report = reportTracker.toView();
                    if (matchArchiveService != null
                            && report.completedRounds() > 0
                            && lastArchivedCompletedRounds != report.completedRounds()) {
                        try {
                            matchArchiveService.archiveReport(roomCode, report, now);
                            lastArchivedCompletedRounds = report.completedRounds();
                        } catch (Exception ignored) {
                        }
                    }
                    broadcastEvent("AWARDS_CEREMONY", cmd.reqId(), report, now);
                }
                default -> throw new TipsyException(ErrorCode.INVALID_STAGE, "未知的房主指令: " + action);
            }
        } catch (TipsyException ex) {
            sendError(cmd.sessionId(), cmd.reqId(), ex.errorCode(), ex.getMessage(), now);
        }
    }

    private void handleGameAction(RoomCommand.GameActionCommand cmd, Instant now) {
        touchActivity(now);
        try {
            RoomPlayer player = requirePlayer(cmd.sessionId());
            if (!player.recordReqIdIfNew(cmd.reqId())) {
                return;
            }
            if (status != RoomStatus.IN_GAME || currentGame == null) {
                throw new TipsyException(ErrorCode.INVALID_STAGE, "当前不在游戏进行阶段");
            }
            if (cmd.phaseVersion() == null || cmd.phaseVersion() != this.phaseVersion) {
                throw new TipsyException(ErrorCode.STALE_PHASE_VERSION);
            }
            if (cmd.actionType() == null || cmd.actionType().isBlank()) {
                throw new TipsyException(ErrorCode.BAD_PROTOCOL, "缺少 actionType");
            }

            PlayerAction action = new PlayerAction(player.playerId(), cmd.actionType(), cmd.data());
            GameStepResult<Object> stepResult;
            try {
                stepResult = currentGame.engine().onAction(currentGameState, currentGameContext, action, now);
            } catch (TipsyException bizEx) {
                throw bizEx;
            } catch (Exception pluginEx) {
                recoverFromPluginFailure(pluginEx, now);
                return;
            }

            applyGameStepResult(stepResult, cmd.reqId(), now);
        } catch (TipsyException ex) {
            sendError(cmd.sessionId(), cmd.reqId(), ex.errorCode(), ex.getMessage(), now);
        }
    }

    private void handleUseItem(RoomCommand.UseItemCommand cmd, Instant now) {
        touchActivity(now);
        try {
            RoomPlayer caller = requirePlayer(cmd.sessionId());
            if (!caller.recordReqIdIfNew(cmd.reqId())) {
                return;
            }
            if (cmd.phaseVersion() != null && cmd.phaseVersion() != this.phaseVersion) {
                throw new TipsyException(ErrorCode.STALE_PHASE_VERSION);
            }

            // 1. 玩家在响应窗口点“认栽直接喝（放弃使用道具）”
            if (cmd.skipWindow()) {
                if (status != RoomStatus.PENALTY_WINDOW || pendingPenaltyPlan == null) {
                    throw new TipsyException(ErrorCode.INVALID_STAGE, "当前不在道具响应窗口");
                }
                pendingWindowResponders.remove(caller.playerId());
                if (pendingWindowResponders.isEmpty()) {
                    commitFinalizedPenalty(pendingPenaltyPlan, pendingSummaryTitle, cmd.reqId(), now);
                } else {
                    broadcastSnapshots(cmd.reqId(), now);
                }
                return;
            }

            RoomPlayer.HeldItemInstance held = caller.findHeldItem(cmd.itemInstanceId())
                    .orElseThrow(() -> new TipsyException(ErrorCode.ITEM_NOT_FOUND));
            ItemCard card = held.card();

            // 2. 惩罚窗口响应卡（反射盾 / 同甘共苦 / 免死金牌）
            if (card.timing() == ItemTiming.IN_PENALTY_WINDOW) {
                if (status != RoomStatus.PENALTY_WINDOW || pendingPenaltyPlan == null) {
                    throw new TipsyException(ErrorCode.ITEM_INVALID_TIMING, "该道具只能在即将受罚的改命窗口打出");
                }

                PenaltyPlan nextPlan = card.applyOnPenalty(
                        pendingPenaltyPlan,
                        caller.playerId(),
                        cmd.targetPlayerId(),
                        buildRoomSnapshot()
                );
                caller.removeHeldItem(held.instanceId());
                pendingWindowResponders.remove(caller.playerId());
                reportTracker.recordItemPlayed(caller.playerId());

                log.info("Player {} used response item {}", caller.playerId(), card.id());
                broadcastToast(caller.nickname() + " 打出【" + card.name() + "】！", "INFO", now);

                pendingPenaltyPlan = nextPlan;
                // 移除暂离 / 已离线 / 不再受罚 / 没有响应卡的旧响应者
                pendingWindowResponders.removeIf(pid -> {
                    RoomPlayer rp = playersById.get(pid);
                    return rp == null || !rp.isActivelyOnline() || !rp.hasPenaltyWindowCard() || !nextPlan.hasPenalizedPlayer(pid);
                });
                // 道具可能制造新的受罚者（拉垫背、反射盾转移），把其中前台在线且仍持响应卡的补进名单
                for (PenaltyEntry entry : nextPlan.entries()) {
                    RoomPlayer rp = playersById.get(entry.playerId());
                    if (rp != null && rp.isActivelyOnline() && rp.hasPenaltyWindowCard() && nextPlan.hasPenalizedPlayer(entry.playerId())) {
                        pendingWindowResponders.add(entry.playerId());
                    }
                }

                // 窗口只在没有任何可响应者时才落锤；一张卡改写计划不应当剥夺其他受罚者的响应权
                if (pendingWindowResponders.isEmpty()) {
                    commitFinalizedPenalty(nextPlan, pendingSummaryTitle, cmd.reqId(), now);
                } else {
                    broadcastSnapshots(cmd.reqId(), now);
                }
                return;
            }

            // 3. 主动卡（如：火上浇油、顺手牵羊）
            if (card.timing() == ItemTiming.PROACTIVE) {
                if (status != RoomStatus.LOBBY && status != RoomStatus.IN_GAME && status != RoomStatus.SUMMARY) {
                    throw new TipsyException(ErrorCode.ITEM_INVALID_TIMING);
                }
                if (card.isStealItemCard()) {
                    String targetId = cmd.targetPlayerId();
                    if (targetId == null || targetId.isBlank() || targetId.equals(caller.playerId())) {
                        throw new TipsyException(ErrorCode.INVALID_TARGET, "请选择一位其他在座玩家");
                    }
                    RoomPlayer target = playersById.get(targetId);
                    if (target == null || !target.isSeated() || target.heldItemCount() <= 0) {
                        throw new TipsyException(ErrorCode.INVALID_TARGET, "对方当前没有可顺走的道具卡");
                    }
                    caller.removeHeldItem(held.instanceId());
                    ItemCard stolen = target.stealRandomItem(random)
                            .orElseThrow(() -> new TipsyException(ErrorCode.ITEM_NOT_FOUND, "对方手里空空如也"));
                    caller.grantItemIfCapacity(stolen);
                    reportTracker.recordItemPlayed(caller.playerId());
                    broadcastToast(caller.nickname() + " 打出【" + card.name() + "】，从 "
                            + target.nickname() + " 顺走了【" + stolen.name() + "】", "INFO", now);
                    broadcastSnapshots(cmd.reqId(), now);
                    return;
                }

                caller.removeHeldItem(held.instanceId());
                reportTracker.recordItemPlayed(caller.playerId());
                this.currentRoundBonusUnits = PenaltyPipeline.roundHalf(this.currentRoundBonusUnits + card.proactiveBonusUnits());
                this.currentRoundBonusLabel = caller.nickname() + " " + card.name();
                log.info("Player {} activated proactive item {}: bonus={}", caller.playerId(), card.id(), currentRoundBonusUnits);
                broadcastToast(caller.nickname() + " 打出【" + card.name() + "】，本局罚酒 +" + PenaltyPipeline.formatUnits(card.proactiveBonusUnits()) + " 杯", "INFO", now);
                broadcastSnapshots(cmd.reqId(), now);
            }
        } catch (TipsyException ex) {
            sendError(cmd.sessionId(), cmd.reqId(), ex.errorCode(), ex.getMessage(), now);
        }
    }

    private void handleQuestCommand(RoomCommand.QuestCommand cmd, Instant now) {
        touchActivity(now);
        try {
            RoomPlayer caller = requirePlayer(cmd.sessionId());
            if (!caller.recordReqIdIfNew(cmd.reqId())) {
                return;
            }
            String action = cmd.action() == null ? "" : cmd.action().trim().toUpperCase();

            switch (action) {
                case "CLAIM_COMPLETE" -> {
                    if (!caller.hasOngoingQuest()) {
                        throw new TipsyException(ErrorCode.INVALID_STAGE, "你当前没有进行中的暗线任务");
                    }
                    if (activeQuestVerification != null) {
                        throw new TipsyException(ErrorCode.INVALID_STAGE, "当前已有暗线正在核验中，请稍候");
                    }
                    RoomPlayer.PlayerQuestState q = caller.activeQuest();
                    Set<String> voters = playersById.values().stream()
                            .filter(p -> p.isActivelyOnline() && !p.playerId().equals(caller.playerId()))
                            .map(RoomPlayer::playerId)
                            .collect(Collectors.toCollection(LinkedHashSet::new));

                    if (voters.isEmpty()) {
                        caller.setActiveQuest(q.withStatus("COMPLETED"));
                        grantRandomCardWithToast(caller, false, now);
                        reportTracker.recordQuestSucceeded(caller.playerId());
                        broadcastToast(caller.nickname() + " 暗线完成", "INFO", now);
                        broadcastSnapshots(cmd.reqId(), now);
                        return;
                    }

                    Instant deadline = now.plusSeconds(QUEST_VERIFY_SECONDS);
                    this.activeQuestVerification = new QuestVerificationRuntime(
                            caller.playerId(),
                            caller.nickname(),
                            q.questId(),
                            q.taskText(),
                            q.rewardUnits(),
                            deadline,
                            voters,
                            new LinkedHashMap<>()
                    );
                    this.hasActiveQuestVerification = true;
                    broadcastToast(caller.nickname() + " 宣称完成暗线，请全桌 " + QUEST_VERIFY_SECONDS + " 秒内核验", "INFO", now);
                    broadcastSnapshots(cmd.reqId(), now);
                }
                case "VOTE_QUEST" -> {
                    if (activeQuestVerification == null) {
                        throw new TipsyException(ErrorCode.INVALID_STAGE, "当前没有待核验的暗线宣告");
                    }
                    if (!activeQuestVerification.eligibleVoterIds().contains(caller.playerId())) {
                        throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "本人不能给自己核验投票");
                    }
                    if (activeQuestVerification.votes().containsKey(caller.playerId())) {
                        throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "你已经投过核验票了");
                    }
                    if (cmd.approve() == null) {
                        throw new TipsyException(ErrorCode.BAD_PROTOCOL, "缺少 approve 核验意见");
                    }
                    activeQuestVerification.votes().put(caller.playerId(), cmd.approve());
                    if (activeQuestVerification.votes().size() >= activeQuestVerification.eligibleVoterIds().size()) {
                        resolveQuestVerification(cmd.reqId(), now);
                    } else {
                        broadcastSnapshots(cmd.reqId(), now);
                    }
                }
                case "ACCUSE_PLAYER" -> {
                    if (caller.accuseCooldownUntil() != null && now.isBefore(caller.accuseCooldownUntil())) {
                        long leftSec = Math.max(1, Duration.between(now, caller.accuseCooldownUntil()).getSeconds());
                        throw new TipsyException(ErrorCode.QUEST_COOLDOWN, "举报冷却中（还剩 " + leftSec + " 秒）");
                    }
                    String suspectId = cmd.targetPlayerId();
                    if (suspectId == null || suspectId.equals(caller.playerId())) {
                        throw new TipsyException(ErrorCode.INVALID_TARGET, "请选择一位其他在座玩家举报");
                    }
                    RoomPlayer suspect = playersById.get(suspectId);
                    if (suspect == null || !suspect.isSeated()) {
                        throw new TipsyException(ErrorCode.INVALID_TARGET, "目标玩家不在场");
                    }

                    caller.setAccuseCooldownUntil(now.plusSeconds(QUEST_ACCUSE_COOLDOWN_SECONDS));

                    if (suspect.hasOngoingQuest()) {
                        RoomPlayer.PlayerQuestState q = suspect.activeQuest();
                        suspect.setActiveQuest(q.withStatus("BUSTED"));
                        // 若被举报者正在等待全桌核验，立即解散核验，防止超时 0 票平票反判成功
                        if (activeQuestVerification != null && activeQuestVerification.claimantId().equals(suspectId)) {
                            activeQuestVerification = null;
                            hasActiveQuestVerification = false;
                        }
                        grantRandomCardWithToast(caller, false, now);
                        reportTracker.recordAccuseHit(caller.playerId());

                        DrinkPenaltyEvent ev = new DrinkPenaltyEvent(
                                null, "REPORT", q.questId(), suspect.playerId(), caller.playerId(),
                                q.caughtPenaltyUnits(),
                                "暗线【" + q.taskText() + "】被 " + caller.nickname() + " 当场识破",
                                false, Map.of()
                        );
                        emitImmediateSidePenalty("拍案抓获成功", caller.nickname() + " 抓获了 " + suspect.nickname() + " 的暗线！",
                                List.of(ev), cmd.reqId(), now);
                    } else {
                        DrinkPenaltyEvent selfEv = new DrinkPenaltyEvent(
                                null, "REPORT", "false_accuse", caller.playerId(), suspect.playerId(),
                                1.0,
                                "误抓好人 " + suspect.nickname() + "（对方无进行中暗线），自罚 1 杯",
                                false, Map.of()
                        );
                        emitImmediateSidePenalty("拍案误抓好人", caller.nickname() + " 举报失误自罚！",
                                List.of(selfEv), cmd.reqId(), now);
                    }
                }
                case "REPORT_FORBIDDEN_WORD" -> {
                    if (activeModifier == null || !activeModifier.hook().isForbiddenWordModifier()) {
                        throw new TipsyException(ErrorCode.INVALID_STAGE, "当前未处于【禁语令】天灾期间");
                    }
                    String offenderId = cmd.targetPlayerId();
                    RoomPlayer offender = offenderId != null ? playersById.get(offenderId) : null;
                    if (offender == null || !offender.isSeated()) {
                        throw new TipsyException(ErrorCode.INVALID_TARGET, "请选择说漏嘴的在座玩家");
                    }
                    reportTracker.recordAccuseHit(caller.playerId());
                    String word = activeModifier.forbiddenWord();
                    DrinkPenaltyEvent ev = new DrinkPenaltyEvent(
                            null, "SYSTEM", "forbidden_word", offender.playerId(), caller.playerId(),
                            0.5,
                            "触发【禁语令】说漏禁词「" + word + "」（由 " + caller.nickname() + " 抓包）",
                            false, Map.of()
                    );
                    emitImmediateSidePenalty("禁语令抓包", offender.nickname() + " 说漏禁词「" + word + "」罚 0.5 杯",
                            List.of(ev), cmd.reqId(), now);
                }
                default -> throw new TipsyException(ErrorCode.BAD_PROTOCOL, "不支持的暗线操作: " + action);
            }
        } catch (TipsyException ex) {
            sendError(cmd.sessionId(), cmd.reqId(), ex.errorCode(), ex.getMessage(), now);
        }
    }

    private void handleSubmitPrompt(RoomCommand.SubmitPromptCommand cmd, Instant now) {
        touchActivity(now);
        try {
            RoomPlayer caller = requirePlayer(cmd.sessionId());
            if (!caller.recordReqIdIfNew(cmd.reqId())) {
                return;
            }
            questionDeck.submitCustomPrompt(cmd.category(), cmd.text());
            if (cmd.persist() && promptLibraryService != null) {
                try {
                    promptLibraryService.addCustomPrompt(cmd.category(), cmd.text());
                } catch (TipsyException ignored) {
                }
            }
            log.info("Custom prompt queued by {}: category={}, persist={}", caller.playerId(), cmd.category(), cmd.persist());
            String toast = cmd.persist()
                    ? "收到一条匿名投稿，已优先入队并保存到永久题库"
                    : "收到一条匿名投稿，将在后续对局优先抽中";
            broadcastToast(toast, "INFO", now);
            broadcastSnapshots(cmd.reqId(), now);
        } catch (TipsyException ex) {
            sendError(cmd.sessionId(), cmd.reqId(), ex.errorCode(), ex.getMessage(), now);
        }
    }

    private void handleRename(RoomCommand.RenameCommand cmd, Instant now) {
        touchActivity(now);
        try {
            RoomPlayer caller = requirePlayer(cmd.sessionId());
            if (!caller.recordReqIdIfNew(cmd.reqId())) {
                return;
            }
            if (status != RoomStatus.LOBBY && status != RoomStatus.SUMMARY) {
                throw new TipsyException(ErrorCode.INVALID_STAGE, "请在局间或大厅修改昵称");
            }
            String cleanNick = cmd.nickname() == null ? "" : cmd.nickname().trim();
            if (cleanNick.isEmpty() || cleanNick.length() > 12) {
                throw new TipsyException(ErrorCode.INVALID_NICKNAME);
            }
            String oldNick = caller.nickname();
            if (cleanNick.equals(oldNick)) {
                broadcastSnapshots(cmd.reqId(), now);
                return;
            }
            caller.setNickname(cleanNick);
            reportTracker.ensurePlayer(caller.playerId(), cleanNick);
            log.info("Player renamed: id={}, oldNick={}, newNick={}", caller.playerId(), oldNick, cleanNick);
            broadcastToast(oldNick + " 改名为 " + cleanNick, "INFO", now);
            broadcastSnapshots(cmd.reqId(), now);
        } catch (TipsyException ex) {
            sendError(cmd.sessionId(), cmd.reqId(), ex.errorCode(), ex.getMessage(), now);
        }
    }

    private void transferHost(RoomPlayer caller, String targetPlayerId, String reqId, Instant now) {
        if (targetPlayerId == null || targetPlayerId.equals(caller.playerId())) {
            throw new TipsyException(ErrorCode.INVALID_TARGET, "请选择一位其他在座玩家移交房主");
        }
        RoomPlayer target = playersById.get(targetPlayerId);
        if (target == null || !target.isSeated()) {
            throw new TipsyException(ErrorCode.INVALID_TARGET, "目标玩家不在场，无法移交房主");
        }
        caller.setHost(false);
        target.setHost(true);
        log.info("Host transferred: from={} to={}", caller.playerId(), target.playerId());
        broadcastToast("房主已移交给 " + target.nickname(), "INFO", now);
        broadcastSnapshots(reqId, now);
    }

    private void resolveQuestVerification(String reqId, Instant now) {
        QuestVerificationRuntime v = this.activeQuestVerification;
        if (v == null) {
            return;
        }
        this.activeQuestVerification = null;
        this.hasActiveQuestVerification = false;

        long approveCount = v.votes().values().stream().filter(Boolean::booleanValue).count();
        long rejectCount = v.votes().values().stream().filter(b -> !b).count();
        RoomPlayer claimant = playersById.get(v.claimantId());

        // 宣告者的暗线已被拍案举报等方式终止（BUSTED）或宣告者已离场：核验自动解散，不再判奖惩
        boolean questAlreadyResolved = claimant == null || !claimant.hasOngoingQuest();
        if (questAlreadyResolved) {
            broadcastSnapshots(null, now);
            return;
        }

        if (approveCount >= rejectCount) {
            if (claimant != null && claimant.activeQuest() != null) {
                claimant.setActiveQuest(claimant.activeQuest().withStatus("COMPLETED"));
                grantRandomCardWithToast(claimant, false, now);
                reportTracker.recordQuestSucceeded(claimant.playerId());
            }
            List<DrinkPenaltyEvent> events = playersById.values().stream()
                    .filter(p -> p.isSeated() && !p.playerId().equals(v.claimantId()))
                    .map(p -> new DrinkPenaltyEvent(
                            null, "QUEST", v.questId(), p.playerId(), v.claimantId(),
                            v.rewardUnits(),
                            v.claimantNickname() + " 潜伏暗线成功",
                            false, Map.of()
                    ))
                    .toList();
            emitImmediateSidePenalty("暗线核验通过", v.claimantNickname() + " 暗线核验通过！其余人陪喝", events, reqId, now);
        } else {
            if (claimant != null && claimant.activeQuest() != null) {
                claimant.setActiveQuest(claimant.activeQuest().withStatus("BUSTED"));
            }
            List<DrinkPenaltyEvent> penalty = claimant != null
                    ? List.of(new DrinkPenaltyEvent(
                            null, "QUEST", v.questId(), claimant.playerId(), null,
                            0.5,
                            "暗线公投被驳回，判定耍赖",
                            false, Map.of()
                    ))
                    : List.of();
            emitImmediateSidePenalty("暗线核验驳回", v.claimantNickname() + " 暗线被全桌驳回，自罚 0.5 杯", penalty, reqId, now);
        }
    }

    private void handleTick(Instant now) {
        if (status == RoomStatus.CLOSED) {
            return;
        }

        boolean snapshotNeeded = false;

        // 0. HTTP 活跃过期：手机既没有 WebSocket 也不再轮询时，判定为离线并触发对局/窗口状态收敛
        List<RoomPlayer> expiredHttpPlayers = new ArrayList<>();
        for (RoomPlayer p : playersById.values()) {
            if (p.expireHttpPresence(now)) {
                expiredHttpPlayers.add(p);
            }
        }
        for (RoomPlayer p : expiredHttpPlayers) {
            onPlayerBecameInactive(p, true, now);
            if (status == RoomStatus.CLOSED) {
                return;
            }
        }

        // 1. 暗线宣告核验超时结算
        if (activeQuestVerification != null && !now.isBefore(activeQuestVerification.deadline())) {
            resolveQuestVerification(null, now);
            snapshotNeeded = false;
        }

        // 2. 惩罚道具响应窗口超时自动落锤
        if (status == RoomStatus.PENALTY_WINDOW && penaltyWindowDeadline != null && !now.isBefore(penaltyWindowDeadline)) {
            commitFinalizedPenalty(pendingPenaltyPlan, pendingSummaryTitle, null, now);
            return;
        }

        // 3. 分阶段宽限期：意外掉线 60s；主动切后台暂离在大厅/结算放宽至 5 分钟，对局中保留座位 3 分钟（回合由 20s 自动跳过处理）
        for (RoomPlayer p : playersById.values()) {
            if (p.presenceStatus() == PresenceStatus.ONLINE || p.inactiveSince() == null) {
                continue;
            }
            long inactiveSec = Duration.between(p.inactiveSince(), now).getSeconds();
            long graceSec = p.isAway()
                    ? (status == RoomStatus.IN_GAME ? AWAY_IN_GAME_GRACE_SECONDS : AWAY_IDLE_GRACE_SECONDS)
                    : DISCONNECT_GRACE_SECONDS;
            if (inactiveSec >= graceSec) {
                boolean wasAway = p.isAway();
                if (p.downgradeAwayToOffline()) {
                    snapshotNeeded = true;
                }
                if (p.isHost()) {
                    Optional<RoomPlayer> newHost = playersById.values().stream()
                            .filter(RoomPlayer::isActivelyOnline)
                            .findFirst();
                    if (newHost.isPresent()) {
                        p.setHost(false);
                        newHost.get().setHost(true);
                        String prefix = wasAway ? "原房主长时间暂离，已移交房主给 " : "原房主离线，已移交房主给 ";
                        broadcastToast(prefix + newHost.get().nickname(), "INFO", now);
                        snapshotNeeded = true;
                    }
                }

                if (status == RoomStatus.IN_GAME && currentGame != null && !p.isNotifiedLeftCurrentRound()) {
                    p.setNotifiedLeftCurrentRound(true);
                    try {
                        GameStepResult<Object> res = currentGame.engine()
                                .onPlayerLeft(currentGameState, currentGameContext, p.playerId(), now);
                        applyGameStepResult(res, null, now);
                        if (res.stateChanged() || res.finished()) {
                            snapshotNeeded = false;
                        }
                        if (status != RoomStatus.IN_GAME) {
                            return;
                        }
                    } catch (TipsyException ignored) {
                    } catch (Exception pluginEx) {
                        recoverFromPluginFailure(pluginEx, now);
                        return;
                    }
                }
            }
        }

        // 3. 驱动当前小游戏定时 Tick
        if (status == RoomStatus.IN_GAME && currentGame != null) {
            if (nextGameTickAt == null || !now.isBefore(nextGameTickAt)) {
                try {
                    GameStepResult<Object> res = currentGame.engine().onTick(currentGameState, currentGameContext, now);
                    if (res.stateChanged() || res.finished()) {
                        applyGameStepResult(res, null, now);
                        return;
                    } else {
                        nextGameTickAt = res.nextTickAt();
                    }
                } catch (TipsyException bizEx) {
                    log.warn("Business exception during onTick: {}", bizEx.getMessage());
                } catch (Exception pluginEx) {
                    recoverFromPluginFailure(pluginEx, now);
                    return;
                }
            }
        }

        if (snapshotNeeded) {
            broadcastSnapshots(null, now);
        }
    }

    private void handleClose(RoomCommand.CloseRoomCommand cmd, Instant now) {
        if (status == RoomStatus.CLOSED) {
            return;
        }
        setStatus(RoomStatus.CLOSED);
        broadcastToast(cmd.reason(), "WARN", now);
    }

    private void startSpecificGame(String gameId, Map<String, Object> options, String reqId, Instant now) {
        if (status != RoomStatus.LOBBY && status != RoomStatus.SUMMARY) {
            throw new TipsyException(ErrorCode.INVALID_STAGE, "请先结束或跳过当前对局");
        }
        GameRegistry.RegisteredGame game = gameRegistry.getRequired(gameId);
        List<PlayerRef> activePlayers = onlinePlayerRefs();
        int count = activePlayers.size();
        if (count < game.descriptor().minPlayers() || count > game.descriptor().maxPlayers()) {
            throw new TipsyException(
                    ErrorCode.PLAYER_COUNT_MISMATCH,
                    String.format("《%s》需要 %d~%d 名在线玩家（当前 %d 人在线）",
                            game.descriptor().name(),
                            game.descriptor().minPlayers(),
                            game.descriptor().maxPlayers(),
                            count)
            );
        }

        roundNumber++;
        // 若开启了随机天灾且当前无天灾，每逢第 2、5、8... 局（或串烧第 2 局起）自动降临新天灾
        if (modifiersEnabled && activeModifier == null && roundNumber >= 2 && (roundNumber % 2 == 0)) {
            rollAndActivateModifier(now);
        }
        // 串烧自动暗线：每 3 局自动为没有活跃暗线的玩家补发暗线
        if (autoQuestsEnabled && roundNumber % 3 == 1) {
            assignSideQuestsToOnlinePlayers(false, now);
        }

        playersById.values().forEach(p -> p.setNotifiedLeftCurrentRound(false));
        GameContext ctx = new GameContext(roomCode, roundNumber, options, random, questionDeck);

        GameStepResult<Object> startResult;
        try {
            startResult = game.engine().onStart(ctx, activePlayers, now);
        } catch (TipsyException bizEx) {
            roundNumber--;
            throw bizEx;
        } catch (Exception pluginEx) {
            roundNumber--;
            recoverFromPluginFailure(pluginEx, now);
            return;
        }

        this.currentGame = game;
        this.currentGameContext = ctx;
        this.currentGameState = startResult.state();
        this.nextGameTickAt = startResult.nextTickAt();
        this.recentGameIds.add(game.descriptor().id());
        if (this.recentGameIds.size() > 6) {
            this.recentGameIds.removeFirst();
        }
        this.lastPaceTag = game.descriptor().pace();

        this.pendingPenaltyPlan = null;
        this.pendingWindowResponders.clear();
        this.penaltyWindowDeadline = null;
        this.lastSummaryTitle = null;
        this.lastPenaltyPlan = null;
        this.phaseVersion++;
        setStatus(RoomStatus.IN_GAME);

        log.info("Game started: round={}, game={}, players={}", roundNumber, game.descriptor().id(), count);

        if (startResult.finished()) {
            enterPenaltyPipelineOrSummary(startResult, reqId, now);
        } else {
            broadcastSnapshots(reqId, now);
        }
    }

    private void startNextPlaylistOrRandomGame(String reqId, Instant now) {
        List<PlayerRef> activePlayers = onlinePlayerRefs();
        GameDescriptor next = playlistOrchestrator.selectNextGame(
                gameRegistry.listDescriptors(),
                activePlayers.size(),
                playlistEnabled ? playlistIntensity : IntensityLevel.WILD,
                recentGameIds,
                lastPaceTag,
                random
        );
        startSpecificGame(next.id(), Map.of(), reqId, now);
    }

    private void rollAndActivateModifier(Instant now) {
        playlistOrchestrator.rollNextModifier(roguelikeRegistry.listModifiers(), previousModifierId, random)
                .ifPresent(hook -> {
                    String word = hook.isForbiddenWordModifier()
                            ? playlistOrchestrator.rollForbiddenWord(random) : null;
                    this.activeModifier = new ActiveModifierRuntime(hook, hook.defaultDurationRounds(), word);
                    this.previousModifierId = hook.id();
                    String banner = word != null
                            ? "天灾降临【" + hook.name() + "】：禁止说「" + word + "」"
                            : "天灾降临【" + hook.name() + "】：" + hook.announcement();
                    broadcastToast(banner, "INFO", now);
                });
    }

    private void assignSideQuestsToOnlinePlayers(boolean toastNotify, Instant now) {
        List<RoomPlayer> online = playersById.values().stream()
                .filter(RoomPlayer::isSeated)
                .toList();
        List<SideQuest> pool = roguelikeRegistry.listSideQuests().stream()
                .filter(q -> online.size() >= q.minPlayers())
                .toList();
        if (online.size() < 2 || pool.isEmpty()) {
            if (toastNotify) {
                throw new TipsyException(ErrorCode.PLAYER_COUNT_MISMATCH, "至少 2 名玩家在线才能派发暗线");
            }
            return;
        }

        for (RoomPlayer holder : online) {
            SideQuest picked = pool.get(random.nextInt(pool.size()));
            String text = picked.descriptionTemplate();
            if (picked.requiresTargetName()) {
                List<RoomPlayer> others = online.stream()
                        .filter(p -> !p.playerId().equals(holder.playerId()))
                        .toList();
                RoomPlayer target = others.get(random.nextInt(others.size()));
                text = text.replace("{targetName}", target.nickname());
            }
            holder.setActiveQuest(new RoomPlayer.PlayerQuestState(
                    picked.id(),
                    text,
                    "ACTIVE",
                    picked.successRewardUnits(),
                    picked.caughtPenaltyUnits()
            ));
        }

        if (toastNotify) {
            broadcastToast("已向全员派发新的潜伏暗线，长按顶栏可偷看", "INFO", now);
        }
    }

    private void kickPlayer(RoomPlayer caller, String targetPlayerId, String reqId, Instant now) {
        if (targetPlayerId == null || targetPlayerId.equals(caller.playerId())) {
            throw new TipsyException(ErrorCode.INVALID_TARGET, "不能踢出自己");
        }
        RoomPlayer target = playersById.remove(targetPlayerId);
        if (target == null) {
            throw new TipsyException(ErrorCode.INVALID_TARGET, "未找到该玩家");
        }
        playersByToken.remove(target.playerToken());
        if (target.sessionId() != null) {
            playersBySession.remove(target.sessionId());
            sendError(target.sessionId(), null, ErrorCode.INVALID_TOKEN, "你已被房主移出房间", now);
            // 等踢人提示发出后再断开连接，而不是立即掐断导致提示丢失
            outboundPort.closeSessionGracefully(target.sessionId(), 4003, "KICKED");
        }

        broadcastToast(target.nickname() + " 已被移出房间", "INFO", now);

        // 改命窗口期踢人：从响应者名单中移除，并把其罚酒条目剔除，无人可响应时立即落锤
        if (status == RoomStatus.PENALTY_WINDOW && pendingPenaltyPlan != null) {
            pendingWindowResponders.remove(targetPlayerId);
            pendingPenaltyPlan = pendingPenaltyPlan.withoutPlayer(targetPlayerId);
            if (pendingWindowResponders.isEmpty()) {
                commitFinalizedPenalty(pendingPenaltyPlan, pendingSummaryTitle, reqId, now);
                return;
            }
            broadcastSnapshots(reqId, now);
            return;
        }

        if (status == RoomStatus.IN_GAME && currentGame != null) {
            try {
                GameStepResult<Object> res = currentGame.engine()
                        .onPlayerLeft(currentGameState, currentGameContext, targetPlayerId, now);
                applyGameStepResult(res, reqId, now);
                return;
            } catch (Exception ex) {
                recoverFromPluginFailure(ex, now);
                return;
            }
        }
        broadcastSnapshots(reqId, now);
    }

    private void applyGameStepResult(GameStepResult<Object> result, String reqId, Instant now) {
        this.currentGameState = result.state();
        this.nextGameTickAt = result.nextTickAt();

        if (result.toastMessage() != null && !result.toastMessage().isBlank()) {
            broadcastToast(result.toastMessage(), "INFO", now);
        }

        if (result.finished()) {
            enterPenaltyPipelineOrSummary(result, reqId, now);
            return;
        }

        if (result.stateChanged()) {
            broadcastSnapshots(reqId, now);
        }
    }

    private void enterPenaltyPipelineOrSummary(GameStepResult<Object> result, String reqId, Instant now) {
        RoomSnapshot snapshot = buildRoomSnapshot();
        List<ModifierHook> hooks = activeModifier != null ? List.of(activeModifier.hook()) : List.of();
        PenaltyPlan evaluatedPlan = penaltyPipeline.evaluate(
                result.penalties(),
                snapshot,
                hooks,
                currentRoundBonusUnits,
                currentRoundBonusLabel
        );

        this.currentRoundBonusUnits = 0.0;
        this.currentRoundBonusLabel = null;
        this.pendingSummaryTitle = result.summaryTitle() != null ? result.summaryTitle() : "本局结束";

        // 优胜者抽卡奖励：从本局未受罚的在线玩家（优先造成惩罚的对手）中抽 1 人发 1 张道具卡
        rewardRoundWinnerCard(result.penalties(), evaluatedPlan, now);

        // 判断是否需要开启 6 秒道具响应窗口（仅当可拦截且受罚前台在线玩家手头持有响应卡时才开启，AWAY 暂离玩家不卡窗口）
        Set<String> responders = new LinkedHashSet<>();
        if (evaluatedPlan.interceptable() && !evaluatedPlan.entries().isEmpty()) {
            for (PenaltyEntry entry : evaluatedPlan.entries()) {
                RoomPlayer rp = playersById.get(entry.playerId());
                if (rp != null && rp.isActivelyOnline() && rp.hasPenaltyWindowCard()) {
                    responders.add(rp.playerId());
                }
            }
        }

        if (!responders.isEmpty()) {
            this.phaseVersion++;
            setStatus(RoomStatus.PENALTY_WINDOW);
            this.pendingPenaltyPlan = evaluatedPlan;
            this.pendingWindowResponders = responders;
            this.penaltyWindowDeadline = now.plusSeconds(PENALTY_WINDOW_SECONDS);
            this.nextGameTickAt = this.penaltyWindowDeadline;

            broadcastEvent("PENALTY_WINDOW", reqId, new PenaltyWindowEventPayload(
                    roundNumber,
                    penaltyWindowDeadline.toEpochMilli(),
                    List.copyOf(responders),
                    evaluatedPlan
            ), now);
            broadcastSnapshots(reqId, now);
            return;
        }

        commitFinalizedPenalty(evaluatedPlan, pendingSummaryTitle, reqId, now);
    }

    private void commitFinalizedPenalty(PenaltyPlan finalPlan, String summaryTitle, String reqId, Instant now) {
        this.phaseVersion++;
        setStatus(RoomStatus.SUMMARY);
        this.nextGameTickAt = null;
        this.pendingPenaltyPlan = null;
        this.pendingWindowResponders.clear();
        this.penaltyWindowDeadline = null;

        String gameName = currentGame != null ? currentGame.descriptor().name() : "酒局结算";
        reportTracker.recordRoundFinished();
        reportTracker.recordPenaltyPlan(gameName, finalPlan, now);

        // 天灾【非酋护体】：给本轮喝得最多的人发 1 张补偿道具卡
        if (activeModifier != null && activeModifier.hook().grantsConsolationCard() && !finalPlan.entries().isEmpty()) {
            finalPlan.entries().stream()
                    .max(Comparator.comparingDouble(PenaltyEntry::units))
                    .map(e -> playersById.get(e.playerId()))
                    .filter(Objects::nonNull)
                    .ifPresent(underdog -> grantRandomCardWithToast(underdog, true, now));
        }

        // 递减当前天灾剩余持续局数
        if (activeModifier != null) {
            int left = activeModifier.remainingRounds() - 1;
            if (left <= 0) {
                activeModifier = null;
            } else {
                activeModifier = new ActiveModifierRuntime(activeModifier.hook(), left, activeModifier.forbiddenWord());
            }
        }

        this.lastSummaryTitle = summaryTitle != null ? summaryTitle : "本局结束";
        this.lastPenaltyPlan = finalPlan;

        log.info("Round finalized: round={}, summary='{}', penaltyEntries={}",
                roundNumber, lastSummaryTitle, finalPlan.entries().size());

        broadcastEvent("PENALTY_FINALIZED", reqId, new PenaltyFinalizedPayload(
                roundNumber,
                gameName,
                lastSummaryTitle,
                finalPlan
        ), now);
        broadcastSnapshots(reqId, now);
    }

    private void emitImmediateSidePenalty(
            String categoryName,
            String summaryTitle,
            List<DrinkPenaltyEvent> rawEvents,
            String reqId,
            Instant now
    ) {
        PenaltyPlan plan = penaltyPipeline.evaluate(rawEvents, buildRoomSnapshot(), List.of());
        reportTracker.recordPenaltyPlan(categoryName, plan, now);
        broadcastToast(summaryTitle, "INFO", now);
        broadcastEvent("PENALTY_FINALIZED", reqId, new PenaltyFinalizedPayload(
                roundNumber,
                categoryName,
                summaryTitle,
                plan
        ), now);
        broadcastSnapshots(reqId, now);
    }

    private void rewardRoundWinnerCard(List<DrinkPenaltyEvent> rawEvents, PenaltyPlan evaluatedPlan, Instant now) {
        if (roguelikeRegistry.listItemCards().isEmpty()) {
            return;
        }
        Set<String> penalized = evaluatedPlan.entries().stream()
                .map(PenaltyEntry::playerId)
                .collect(Collectors.toSet());

        RoomPlayer chosen = null;
        if (rawEvents != null) {
            for (DrinkPenaltyEvent ev : rawEvents) {
                if (ev.causedByPlayerId() != null && !penalized.contains(ev.causedByPlayerId())) {
                    RoomPlayer candidate = playersById.get(ev.causedByPlayerId());
                    if (candidate != null && candidate.isSeated()
                            && isCurrentRoundParticipant(candidate.playerId())
                            && candidate.heldItemCount() < RoomPlayer.MAX_HELD_ITEMS) {
                        chosen = candidate;
                        break;
                    }
                }
            }
        }

        if (chosen == null) {
            List<RoomPlayer> winners = playersById.values().stream()
                    .filter(p -> p.isSeated()
                            && isCurrentRoundParticipant(p.playerId())
                            && !penalized.contains(p.playerId())
                            && p.heldItemCount() < RoomPlayer.MAX_HELD_ITEMS)
                    .toList();
            if (!winners.isEmpty()) {
                chosen = winners.get(random.nextInt(winners.size()));
            }
        }

        if (chosen != null) {
            grantRandomCardWithToast(chosen, false, now);
        }
    }

    private boolean isCurrentRoundParticipant(String playerId) {
        return currentGame == null
                || currentGameState == null
                || currentGame.engine().isParticipant(currentGameState, playerId);
    }

    private void grantRandomCardWithToast(RoomPlayer recipient, boolean isConsolation, Instant now) {
        roguelikeRegistry.drawRandomItem(random).ifPresent(card -> {
            Optional<HeldItemDto> granted = recipient.grantItemIfCapacity(card);
            if (granted.isPresent() && recipient.isActivelyOnline() && recipient.sessionId() != null) {
                String prefix = isConsolation ? "非酋护体补偿手牌：" : "获得道具卡：";
                sendToSession(recipient.sessionId(), "TOAST", null,
                        new ToastPayload(prefix + "【" + card.name() + "】", "INFO"), now);
            }
        });
    }

    private RoomSnapshot buildRoomSnapshot() {
        return new RoomSnapshot(
                roomCode,
                roundNumber,
                playersById.values().stream().map(RoomPlayer::toPlayerRef).toList(),
                reportTracker.totalUnitsSnapshot(),
                random
        );
    }

    private void recoverFromPluginFailure(Exception ex, Instant now) {
        String failedGameId = currentGame != null ? currentGame.descriptor().id() : "UNKNOWN";
        log.error("Plugin runtime failure isolated in room={}, game={}", roomCode, failedGameId, ex);
        this.currentGame = null;
        this.currentGameState = null;
        this.currentGameContext = null;
        this.nextGameTickAt = null;
        this.pendingPenaltyPlan = null;
        this.pendingWindowResponders.clear();
        this.penaltyWindowDeadline = null;
        this.phaseVersion++;
        setStatus(RoomStatus.LOBBY);

        ErrorPayload err = new ErrorPayload(
                ErrorCode.PLUGIN_RUNTIME_ERROR.code(),
                ErrorCode.PLUGIN_RUNTIME_ERROR.defaultMessage()
        );
        broadcastEvent("ERROR", null, err, now);
        broadcastSnapshots(null, now);
    }

    private RoomPlayer requirePlayer(String sessionId) {
        RoomPlayer p = playersBySession.get(sessionId);
        if (p == null) {
            throw new TipsyException(ErrorCode.INVALID_TOKEN, "尚未入座或连接已失效，请重新连接");
        }
        return p;
    }

    private List<PlayerRef> onlinePlayerRefs() {
        return playersById.values().stream()
                .filter(RoomPlayer::isSeated)
                .map(RoomPlayer::toPlayerRef)
                .toList();
    }

    private static IntensityLevel parseIntensity(Object raw, IntensityLevel fallback) {
        if (raw == null) {
            return fallback;
        }
        try {
            return IntensityLevel.valueOf(String.valueOf(raw).trim().toUpperCase());
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private void touchActivity(Instant now) {
        this.lastActiveAt = now;
    }

    private void updateAllDisconnectedMarker(Instant now) {
        boolean anyOnlinePlayer = playersById.values().stream().anyMatch(RoomPlayer::isActivelyOnline);
        if (!anyOnlinePlayer && displaySessions.isEmpty()) {
            if (allDisconnectedSince == null) {
                allDisconnectedSince = now;
            }
        } else {
            allDisconnectedSince = null;
        }
    }

    private void setStatus(RoomStatus newStatus) {
        this.status = newStatus;
        this.volatileStatus = newStatus;
    }

    private void handleSync(RoomCommand.SyncCommand cmd, Instant now) {
        touchActivity(now);
        RoomPlayer player = playersBySession.get(cmd.sessionId());
        boolean isDisplay = displaySessions.contains(cmd.sessionId());
        if (player == null && !isDisplay) {
            sendError(cmd.sessionId(), cmd.reqId(), ErrorCode.INVALID_TOKEN, ErrorCode.INVALID_TOKEN.defaultMessage(), now);
            return;
        }
        long syncSeq = ++seq;
        // SYNC 快照也是对外下发过的 seq，必须同步推进 lastBroadcastSnapshotSeq，
        // 否则后续 HTTP /sync 会下发更小的 seq，被前端 `env.seq < lastSnapshotSeq` 过滤丢弃
        this.lastBroadcastSnapshotSeq = Math.max(this.lastBroadcastSnapshotSeq, syncSeq);
        SharedSnapshotContext shared = buildSharedSnapshotContext();
        StateSnapshotPayload payload = player != null
                ? buildPlayerSnapshotPayload(player, shared)
                : buildDisplaySnapshotPayload(shared);
        outboundPort.sendToSession(cmd.sessionId(), new S2CEnvelope(
                "STATE_SNAPSHOT", cmd.reqId(), syncSeq, phaseVersion, now.toEpochMilli(), payload
        ));
    }

    private void broadcastSnapshots(String triggerReqId, Instant now) {
        long snapshotSeq = ++seq;
        this.lastBroadcastSnapshotSeq = snapshotSeq;
        SharedSnapshotContext shared = buildSharedSnapshotContext();

        for (RoomPlayer player : playersById.values()) {
            if (!player.isActivelyOnline() || player.sessionId() == null) {
                continue;
            }
            StateSnapshotPayload payload = buildPlayerSnapshotPayload(player, shared);
            outboundPort.sendToSession(player.sessionId(), new S2CEnvelope(
                    "STATE_SNAPSHOT", triggerReqId, snapshotSeq, phaseVersion, now.toEpochMilli(), payload
            ));
        }

        if (!displaySessions.isEmpty()) {
            StateSnapshotPayload displayPayload = buildDisplaySnapshotPayload(shared);
            for (String displaySession : displaySessions) {
                outboundPort.sendToSession(displaySession, new S2CEnvelope(
                        "STATE_SNAPSHOT", triggerReqId, snapshotSeq, phaseVersion, now.toEpochMilli(), displayPayload
                ));
            }
        }
    }

    private SharedSnapshotContext buildSharedSnapshotContext() {
        List<PlayerPublicDto> publicPlayers = playersById.values().stream()
                .map(p -> new PlayerPublicDto(
                        p.playerId(),
                        p.nickname(),
                        p.seatNumber(),
                        p.isHost(),
                        p.isSeated(),
                        p.presenceStatus().name(),
                        p.heldItemCount(),
                        p.hasOngoingQuest()
                ))
                .toList();
        List<GameDescriptor> catalog = (status == RoomStatus.LOBBY) ? gameRegistry.listDescriptors() : List.of();
        GameDescriptor activeDesc = currentGame != null ? currentGame.descriptor() : null;
        RoomReportTracker.ReportView reportView = reportTracker.toView();

        ActiveModifierDto modDto = activeModifier != null
                ? new ActiveModifierDto(
                        activeModifier.hook().id(),
                        activeModifier.hook().name(),
                        activeModifier.hook().announcement(),
                        activeModifier.remainingRounds(),
                        activeModifier.forbiddenWord()
                ) : null;

        PlaylistConfigDto playlistDto = new PlaylistConfigDto(
                playlistEnabled,
                playlistIntensity.name(),
                modifiersEnabled,
                autoQuestsEnabled,
                currentRoundBonusUnits,
                currentRoundBonusLabel,
                questionDeck.activePackCode()
        );

        HostStageControlsDto stageControls = (status == RoomStatus.IN_GAME && currentGame != null)
                ? new HostStageControlsDto(
                        currentGame.engine().supportsSkipTurn(),
                        currentGame.engine().supportsRerollPrompt(),
                        currentGameState != null && currentGame.engine().supportsAdvancePhase(currentGameState)
                ) : null;

        return new SharedSnapshotContext(
                publicPlayers,
                catalog,
                activeDesc,
                reportView,
                modDto,
                playlistDto,
                questionDeck.pendingCustomCount(),
                stageControls
        );
    }

    private StateSnapshotPayload buildPlayerSnapshotPayload(RoomPlayer player, SharedSnapshotContext shared) {
        Object isolatedGameView = (currentGame != null && currentGameState != null)
                ? currentGame.engine().buildPlayerView(currentGameState, player.playerId())
                : null;
        boolean selfSpectating = status == RoomStatus.IN_GAME
                && currentGame != null
                && currentGameState != null
                && !currentGame.engine().isParticipant(currentGameState, player.playerId());
        PenaltyWindowViewDto windowView = buildPenaltyWindowView(player.playerId());
        MyQuestDto myQuestDto = player.activeQuest() != null
                ? new MyQuestDto(
                        player.activeQuest().questId(),
                        player.activeQuest().taskText(),
                        player.activeQuest().status()
                ) : null;
        QuestVerificationDto qvPlayerDto = buildQuestVerificationDto(player.playerId());

        return new StateSnapshotPayload(
                roomCode,
                status.name(),
                roundNumber,
                ClientRole.PLAYER.name(),
                player.playerId(),
                player.isHost(),
                shared.publicPlayers(),
                displaySessions.size(),
                shared.catalog(),
                shared.activeDesc(),
                isolatedGameView,
                status == RoomStatus.PENALTY_WINDOW ? pendingSummaryTitle : lastSummaryTitle,
                status == RoomStatus.PENALTY_WINDOW ? pendingPenaltyPlan : lastPenaltyPlan,
                shared.reportView(),
                player.toHeldItemDtos(),
                myQuestDto,
                shared.modDto(),
                shared.playlistDto(),
                windowView,
                qvPlayerDto,
                shared.customPromptsCount(),
                shared.stageControls(),
                selfSpectating
        );
    }

    private StateSnapshotPayload buildDisplaySnapshotPayload(SharedSnapshotContext shared) {
        Object screenGameView = (currentGame != null && currentGameState != null)
                ? currentGame.engine().buildScreenView(currentGameState)
                : null;
        PenaltyWindowViewDto displayWindowView = buildPenaltyWindowView(null);
        QuestVerificationDto qvDisplayDto = buildQuestVerificationDto(null);

        return new StateSnapshotPayload(
                roomCode,
                status.name(),
                roundNumber,
                ClientRole.DISPLAY.name(),
                null,
                false,
                shared.publicPlayers(),
                displaySessions.size(),
                shared.catalog(),
                shared.activeDesc(),
                screenGameView,
                status == RoomStatus.PENALTY_WINDOW ? pendingSummaryTitle : lastSummaryTitle,
                status == RoomStatus.PENALTY_WINDOW ? pendingPenaltyPlan : lastPenaltyPlan,
                shared.reportView(),
                List.of(),
                null,
                shared.modDto(),
                shared.playlistDto(),
                displayWindowView,
                qvDisplayDto,
                shared.customPromptsCount(),
                shared.stageControls(),
                false
        );
    }

    private record SharedSnapshotContext(
            List<PlayerPublicDto> publicPlayers,
            List<GameDescriptor> catalog,
            GameDescriptor activeDesc,
            RoomReportTracker.ReportView reportView,
            ActiveModifierDto modDto,
            PlaylistConfigDto playlistDto,
            int customPromptsCount,
            HostStageControlsDto stageControls
    ) {
    }

    private PenaltyWindowViewDto buildPenaltyWindowView(String viewerId) {
        if (status != RoomStatus.PENALTY_WINDOW || pendingPenaltyPlan == null || penaltyWindowDeadline == null) {
            return null;
        }
        boolean canRespond = viewerId != null && pendingWindowResponders.contains(viewerId);
        List<String> responderNames = pendingWindowResponders.stream()
                .map(pid -> playersById.containsKey(pid) ? playersById.get(pid).nickname() : "酒友")
                .toList();
        return new PenaltyWindowViewDto(
                penaltyWindowDeadline.toEpochMilli(),
                List.copyOf(pendingWindowResponders),
                responderNames,
                canRespond,
                pendingPenaltyPlan
        );
    }

    private QuestVerificationDto buildQuestVerificationDto(String viewerId) {
        QuestVerificationRuntime v = activeQuestVerification;
        if (v == null) {
            return null;
        }
        int approved = (int) v.votes().values().stream().filter(Boolean::booleanValue).count();
        int rejected = (int) v.votes().values().stream().filter(b -> !b).count();
        boolean canVote = viewerId != null
                && v.eligibleVoterIds().contains(viewerId)
                && !v.votes().containsKey(viewerId);
        return new QuestVerificationDto(
                v.claimantId(),
                v.claimantNickname(),
                v.taskText(),
                v.deadline().toEpochMilli(),
                approved,
                rejected,
                v.eligibleVoterIds().size(),
                canVote
        );
    }

    private void broadcastToast(String message, String level, Instant now) {
        broadcastEvent("TOAST", null, new ToastPayload(message, level), now);
    }

    private void broadcastEvent(String type, String reqId, Object payload, Instant now) {
        long eventSeq = ++seq;
        S2CEnvelope env = new S2CEnvelope(type, reqId, eventSeq, phaseVersion, now.toEpochMilli(), payload);
        for (RoomPlayer player : playersById.values()) {
            if (player.isActivelyOnline() && player.sessionId() != null) {
                outboundPort.sendToSession(player.sessionId(), env);
            }
        }
        for (String displaySession : displaySessions) {
            outboundPort.sendToSession(displaySession, env);
        }
    }

    private void sendToSession(String sessionId, String type, String reqId, Object payload, Instant now) {
        long eventSeq = ++seq;
        outboundPort.sendToSession(sessionId, new S2CEnvelope(
                type, reqId, eventSeq, phaseVersion, now.toEpochMilli(), payload
        ));
    }

    private void sendError(String sessionId, String reqId, ErrorCode code, String message, Instant now) {
        long eventSeq = ++seq;
        S2CEnvelope errEnv = new S2CEnvelope(
                "ERROR", reqId, eventSeq, phaseVersion, now.toEpochMilli(), new ErrorPayload(code.code(), message)
        );
        if (sessionId != null && sessionId.startsWith("HTTP:")) {
            this.capturedHttpReply = errEnv;
            return;
        }
        if (sessionId != null) {
            outboundPort.sendToSession(sessionId, errEnv);
        }
    }

    private record ActiveModifierRuntime(ModifierHook hook, int remainingRounds, String forbiddenWord) {
    }

    private record QuestVerificationRuntime(
            String claimantId,
            String claimantNickname,
            String questId,
            String taskText,
            double rewardUnits,
            Instant deadline,
            Set<String> eligibleVoterIds,
            Map<String, Boolean> votes
    ) {
    }

    public record QuestVerificationDto(
            String claimantId,
            String claimantNickname,
            String taskText,
            long deadlineMs,
            int approveCount,
            int rejectCount,
            int totalEligibleVoters,
            boolean canVote
    ) {
    }

    public record JoinAckPayload(
            String roomCode,
            String role,
            String playerId,
            String playerToken,
            String nickname,
            boolean host
    ) {
    }

    public record PlayerPublicDto(
            String playerId,
            String nickname,
            int seatNumber,
            boolean host,
            boolean online,
            String presence,
            int itemCount,
            boolean hasActiveQuest
    ) {
    }

    public record MyQuestDto(
            String questId,
            String taskText,
            String status
    ) {
    }

    public record ActiveModifierDto(
            String id,
            String name,
            String announcement,
            int remainingRounds,
            String forbiddenWord
    ) {
    }

    public record PlaylistConfigDto(
            boolean enabled,
            String intensity,
            boolean modifiersEnabled,
            boolean autoQuestsEnabled,
            double roundBonusUnits,
            String roundBonusLabel,
            String promptPack
    ) {
    }

    public record PenaltyWindowViewDto(
            long deadlineMs,
            List<String> responderPlayerIds,
            List<String> responderNicknames,
            boolean canRespond,
            PenaltyPlan pendingPlan
    ) {
    }

    public record PenaltyWindowEventPayload(
            int roundNumber,
            long deadlineMs,
            List<String> responderPlayerIds,
            PenaltyPlan pendingPlan
    ) {
    }

    public record HostStageControlsDto(
            boolean canSkipTurn,
            boolean canRerollPrompt,
            boolean canAdvancePhase
    ) {
    }

    public record StateSnapshotPayload(
            String roomCode,
            String roomStatus,
            int roundNumber,
            String viewerRole,
            String selfPlayerId,
            boolean selfIsHost,
            List<PlayerPublicDto> players,
            int displayCount,
            List<GameDescriptor> availableGames,
            GameDescriptor activeGame,
            Object gameView,
            String summaryTitle,
            PenaltyPlan lastPenaltyPlan,
            RoomReportTracker.ReportView report,
            List<HeldItemDto> myItems,
            MyQuestDto myQuest,
            ActiveModifierDto activeModifier,
            PlaylistConfigDto playlist,
            PenaltyWindowViewDto penaltyWindow,
            QuestVerificationDto questVerification,
            int pendingCustomPrompts,
            HostStageControlsDto stageControls,
            boolean selfSpectating
    ) {
    }

    public record PenaltyFinalizedPayload(
            int roundNumber,
            String gameName,
            String summaryTitle,
            PenaltyPlan penaltyPlan
    ) {
    }

    public record ToastPayload(String message, String level) {
    }

    public record ErrorPayload(int code, String message) {
    }
}
