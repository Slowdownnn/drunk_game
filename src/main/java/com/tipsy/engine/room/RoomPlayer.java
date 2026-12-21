package com.tipsy.engine.room;

import com.tipsy.engine.spi.HeldItemDto;
import com.tipsy.engine.spi.ItemCard;
import com.tipsy.engine.spi.ItemTiming;
import com.tipsy.engine.spi.PlayerRef;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.random.RandomGenerator;

public class RoomPlayer {

    private static final int MAX_RECENT_REQ_IDS = 32;
    public static final int MAX_HELD_ITEMS = 2;

    private final String playerId;
    private final String playerToken;
    private final int seatNumber;
    private String nickname;
    private boolean host;
    private boolean wsConnected;
    private PresenceStatus presenceStatus;
    private Instant httpPresenceUntil;
    private Instant inactiveSince;
    private boolean notifiedLeftCurrentRound;
    private String sessionId;

    private final Deque<String> recentReqIds = new ArrayDeque<>(MAX_RECENT_REQ_IDS);
    private final List<HeldItemInstance> heldItems = new ArrayList<>(MAX_HELD_ITEMS);
    private PlayerQuestState activeQuest;
    private Instant accuseCooldownUntil;

    public RoomPlayer(String playerId, String playerToken, int seatNumber, String nickname, boolean host, String sessionId) {
        this.playerId = playerId;
        this.playerToken = playerToken;
        this.seatNumber = seatNumber;
        this.nickname = nickname;
        this.host = host;
        this.wsConnected = true;
        this.presenceStatus = PresenceStatus.ONLINE;
        this.sessionId = sessionId;
    }

    public boolean recordReqIdIfNew(String reqId) {
        if (reqId == null || reqId.isBlank()) {
            return true;
        }
        if (recentReqIds.contains(reqId)) {
            return false;
        }
        recentReqIds.addLast(reqId);
        while (recentReqIds.size() > MAX_RECENT_REQ_IDS) {
            recentReqIds.removeFirst();
        }
        return true;
    }

    public Optional<HeldItemDto> grantItemIfCapacity(ItemCard card) {
        if (card == null || heldItems.size() >= MAX_HELD_ITEMS) {
            return Optional.empty();
        }
        String instId = "itm-" + UUID.randomUUID().toString().substring(0, 8);
        HeldItemInstance inst = new HeldItemInstance(instId, card);
        heldItems.add(inst);
        return Optional.of(inst.toDto());
    }

    public Optional<HeldItemInstance> findHeldItem(String instanceId) {
        if (instanceId == null) {
            return Optional.empty();
        }
        return heldItems.stream().filter(i -> i.instanceId().equals(instanceId)).findFirst();
    }

    public boolean removeHeldItem(String instanceId) {
        return heldItems.removeIf(i -> i.instanceId().equals(instanceId));
    }

    public Optional<ItemCard> stealRandomItem(RandomGenerator random) {
        if (heldItems.isEmpty()) {
            return Optional.empty();
        }
        int idx = random.nextInt(heldItems.size());
        HeldItemInstance stolen = heldItems.remove(idx);
        return Optional.of(stolen.card());
    }

    public boolean hasPenaltyWindowCard() {
        return heldItems.stream().anyMatch(i -> i.card().timing() == ItemTiming.IN_PENALTY_WINDOW);
    }

    public int heldItemCount() {
        return heldItems.size();
    }

    public List<HeldItemDto> toHeldItemDtos() {
        return heldItems.stream().map(HeldItemInstance::toDto).toList();
    }

    public PlayerQuestState activeQuest() {
        return activeQuest;
    }

    public void setActiveQuest(PlayerQuestState activeQuest) {
        this.activeQuest = activeQuest;
    }

    public boolean hasOngoingQuest() {
        return activeQuest != null && "ACTIVE".equals(activeQuest.status());
    }

    public Instant accuseCooldownUntil() {
        return accuseCooldownUntil;
    }

    public void setAccuseCooldownUntil(Instant accuseCooldownUntil) {
        this.accuseCooldownUntil = accuseCooldownUntil;
    }

    public PlayerRef toPlayerRef() {
        return new PlayerRef(playerId, nickname, seatNumber, isSeated(), isAway());
    }

    public String playerId() {
        return playerId;
    }

    public String playerToken() {
        return playerToken;
    }

    public int seatNumber() {
        return seatNumber;
    }

    public String nickname() {
        return nickname;
    }

    public void setNickname(String nickname) {
        this.nickname = nickname;
    }

    public boolean isHost() {
        return host;
    }

    public void setHost(boolean host) {
        this.host = host;
    }

    public PresenceStatus presenceStatus() {
        return presenceStatus;
    }

    /** 玩家页面正处于前台活跃连接状态（WebSocket 或最近 HTTP 同步在线，且未切后台暂离）。 */
    public boolean isActivelyOnline() {
        return presenceStatus == PresenceStatus.ONLINE;
    }

    /** 玩家处于手机切后台主动暂离状态。 */
    public boolean isAway() {
        return presenceStatus == PresenceStatus.AWAY;
    }

    /** 玩家仍在酒桌座位中（前台在线或宽限期内暂离，不含已掉线 OFFLINE）。 */
    public boolean isSeated() {
        return presenceStatus != PresenceStatus.OFFLINE;
    }

    public boolean hasActiveWsSession() {
        return wsConnected && sessionId != null;
    }

    /** 兼容语义：前台在线视为 connected。 */
    public boolean isConnected() {
        return isActivelyOnline();
    }

    public boolean markConnected(String newSessionId) {
        boolean wasActivelyOnline = isActivelyOnline();
        this.wsConnected = true;
        this.presenceStatus = PresenceStatus.ONLINE;
        this.inactiveSince = null;
        this.sessionId = newSessionId;
        return !wasActivelyOnline;
    }

    public boolean markAway(Instant when) {
        boolean wasActivelyOnline = isActivelyOnline();
        this.wsConnected = false;
        this.httpPresenceUntil = null;
        this.sessionId = null;
        if (this.inactiveSince == null) {
            this.inactiveSince = when;
        }
        if (this.presenceStatus != PresenceStatus.OFFLINE) {
            this.presenceStatus = PresenceStatus.AWAY;
        }
        return wasActivelyOnline;
    }

    public boolean markDisconnected(Instant when) {
        boolean wasActivelyOnline = isActivelyOnline();
        this.wsConnected = false;
        this.sessionId = null;
        if (this.httpPresenceUntil != null && when.isBefore(this.httpPresenceUntil)) {
            if (this.inactiveSince == null) {
                this.inactiveSince = when;
            }
            return false;
        }
        this.httpPresenceUntil = null;
        if (this.presenceStatus != PresenceStatus.AWAY) {
            this.presenceStatus = PresenceStatus.OFFLINE;
            if (this.inactiveSince == null) {
                this.inactiveSince = when;
            }
        }
        return wasActivelyOnline;
    }

    /** 记录一次 HTTP 活跃；返回 true 表示玩家从 AWAY 或 OFFLINE 恢复为前台 ONLINE。 */
    public boolean touchHttpPresence(Instant when, java.time.Duration ttl) {
        boolean wasActivelyOnline = isActivelyOnline();
        this.httpPresenceUntil = when.plus(ttl);
        this.presenceStatus = PresenceStatus.ONLINE;
        this.inactiveSince = null;
        return !wasActivelyOnline;
    }

    /** HTTP 活跃过期；返回 true 表示玩家因此变为 OFFLINE。 */
    public boolean expireHttpPresence(Instant now) {
        if (httpPresenceUntil != null && !now.isBefore(httpPresenceUntil)) {
            httpPresenceUntil = null;
            if (!wsConnected && presenceStatus == PresenceStatus.ONLINE) {
                presenceStatus = PresenceStatus.OFFLINE;
                inactiveSince = now;
                return true;
            }
        }
        return false;
    }

    /** 暂离超过当前阶段宽限期后降级为 OFFLINE。 */
    public boolean downgradeAwayToOffline() {
        if (presenceStatus == PresenceStatus.AWAY) {
            presenceStatus = PresenceStatus.OFFLINE;
            return true;
        }
        return false;
    }

    public Instant inactiveSince() {
        return inactiveSince;
    }

    public Instant disconnectedAt() {
        return inactiveSince;
    }

    public boolean isNotifiedLeftCurrentRound() {
        return notifiedLeftCurrentRound;
    }

    public void setNotifiedLeftCurrentRound(boolean notifiedLeftCurrentRound) {
        this.notifiedLeftCurrentRound = notifiedLeftCurrentRound;
    }

    public String sessionId() {
        return sessionId;
    }

    public record HeldItemInstance(String instanceId, ItemCard card) {
        public HeldItemDto toDto() {
            return new HeldItemDto(
                    instanceId,
                    card.id(),
                    card.name(),
                    card.description(),
                    card.timing().name(),
                    card.requiresTargetPlayer()
            );
        }
    }

    public record PlayerQuestState(
            String questId,
            String taskText,
            String status,
            double rewardUnits,
            double caughtPenaltyUnits
    ) {
        public PlayerQuestState withStatus(String nextStatus) {
            return new PlayerQuestState(questId, taskText, nextStatus, rewardUnits, caughtPenaltyUnits);
        }
    }
}
