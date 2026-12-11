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
    private boolean connected;
    private Instant httpPresenceUntil;
    private Instant disconnectedAt;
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
        this.connected = true;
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
        return new PlayerRef(playerId, nickname, seatNumber, isConnected());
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

    /** WebSocket 在线，或最近仍在通过 HTTP 同步/动作接口活跃，都视为在线。 */
    public boolean isConnected() {
        return connected || httpPresenceUntil != null;
    }

    public void markConnected(String newSessionId) {
        this.connected = true;
        this.disconnectedAt = null;
        this.sessionId = newSessionId;
    }

    public void markDisconnected(Instant when) {
        this.connected = false;
        this.disconnectedAt = when;
        this.sessionId = null;
    }

    /** 记录一次 HTTP 活跃；返回 true 表示玩家因此从离线恢复为在线。 */
    public boolean touchHttpPresence(Instant when, java.time.Duration ttl) {
        boolean wasOnline = isConnected();
        this.httpPresenceUntil = when.plus(ttl);
        if (!this.connected) {
            this.disconnectedAt = when;
        }
        return !wasOnline;
    }

    /** HTTP 活跃过期；返回 true 表示玩家因此变为离线。 */
    public boolean expireHttpPresence(Instant now) {
        if (httpPresenceUntil != null && !now.isBefore(httpPresenceUntil)) {
            httpPresenceUntil = null;
            return !connected;
        }
        return false;
    }

    public Instant disconnectedAt() {
        return disconnectedAt;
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
