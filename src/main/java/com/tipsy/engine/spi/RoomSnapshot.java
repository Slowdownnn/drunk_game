package com.tipsy.engine.spi;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.random.RandomGenerator;

public record RoomSnapshot(
        String roomCode,
        int roundNumber,
        List<PlayerRef> players,
        Map<String, Double> playerTotalUnits,
        RandomGenerator random
) {
    public RoomSnapshot(String roomCode, int roundNumber, List<PlayerRef> players) {
        this(roomCode, roundNumber, players, Map.of(), null);
    }

    public RoomSnapshot {
        players = players == null ? List.of() : List.copyOf(players);
        playerTotalUnits = playerTotalUnits == null ? Map.of() : Map.copyOf(playerTotalUnits);
    }

    public Optional<PlayerRef> findPlayer(String playerId) {
        return players.stream().filter(p -> p.playerId().equals(playerId)).findFirst();
    }

    public String nicknameOf(String playerId) {
        return findPlayer(playerId).map(PlayerRef::nickname).orElse("神秘酒友");
    }

    public double totalUnitsOf(String playerId) {
        return playerTotalUnits.getOrDefault(playerId, 0.0);
    }
}
