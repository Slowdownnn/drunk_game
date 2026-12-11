package com.tipsy.engine.room;

import com.tipsy.engine.common.ErrorCode;
import com.tipsy.engine.common.TipsyException;
import com.tipsy.engine.spi.GameDescriptor;
import com.tipsy.engine.spi.GameMeta;
import com.tipsy.engine.spi.MiniGame;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class GameRegistry {

    private static final Logger log = LoggerFactory.getLogger(GameRegistry.class);

    private final Map<String, RegisteredGame> games = new LinkedHashMap<>();

    @SuppressWarnings("unchecked")
    public GameRegistry(List<MiniGame<?>> discoveredGames) {
        if (discoveredGames != null) {
            List<MiniGame<?>> sorted = discoveredGames.stream()
                    .sorted(Comparator.comparing(g -> {
                        GameMeta meta = AopUtils.getTargetClass(g).getAnnotation(GameMeta.class);
                        return meta != null ? meta.id() : g.getClass().getName();
                    }))
                    .toList();
            for (MiniGame<?> raw : sorted) {
                Class<?> targetClass = AopUtils.getTargetClass(raw);
                GameMeta meta = targetClass.getAnnotation(GameMeta.class);
                if (meta == null) {
                    log.warn("Ignoring MiniGame bean {} without @GameMeta annotation", targetClass.getName());
                    continue;
                }
                if (games.containsKey(meta.id())) {
                    throw new IllegalStateException("Duplicate @GameMeta id registered: " + meta.id());
                }
                GameDescriptor descriptor = GameDescriptor.fromMeta(meta);
                games.put(meta.id(), new RegisteredGame(descriptor, (MiniGame<Object>) raw));
                log.info("Registered mini-game plugin: {} ({}) [{}~{} players]",
                        meta.id(), meta.name(), meta.minPlayers(), meta.maxPlayers());
            }
        }
    }

    public List<GameDescriptor> listDescriptors() {
        return games.values().stream().map(RegisteredGame::descriptor).toList();
    }

    public List<RegisteredGame> findEligible(int onlinePlayerCount) {
        return games.values().stream()
                .filter(g -> onlinePlayerCount >= g.descriptor().minPlayers()
                        && onlinePlayerCount <= g.descriptor().maxPlayers())
                .toList();
    }

    public RegisteredGame getRequired(String gameId) {
        if (gameId == null || !games.containsKey(gameId)) {
            throw new TipsyException(ErrorCode.GAME_NOT_FOUND, "未找到小游戏: " + gameId);
        }
        return games.get(gameId);
    }

    public record RegisteredGame(GameDescriptor descriptor, MiniGame<Object> engine) {
    }
}
