package com.tipsy.engine.playlist;

import com.tipsy.engine.common.ErrorCode;
import com.tipsy.engine.common.TipsyException;
import com.tipsy.engine.spi.GameDescriptor;
import com.tipsy.engine.spi.IntensityLevel;
import com.tipsy.engine.spi.ModifierHook;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.random.RandomGenerator;

/**
 * 串烧编排器：按在座人数、氛围尺度与快慢节奏交替挑选下一局游戏与全局天灾。
 */
@Component
public class PlaylistOrchestrator {

    private static final List<String> FORBIDDEN_WORDS = List.of(
            "我", "喝", "真的", "不行", "没有", "随便", "可以"
    );

    public GameDescriptor selectNextGame(
            List<GameDescriptor> catalog,
            int onlinePlayers,
            IntensityLevel maxIntensity,
            List<String> recentGameIds,
            String lastPace,
            RandomGenerator random
    ) {
        List<GameDescriptor> byCount = catalog.stream()
                .filter(g -> onlinePlayers >= g.minPlayers() && onlinePlayers <= g.maxPlayers())
                .toList();
        if (byCount.isEmpty()) {
            throw new TipsyException(ErrorCode.PLAYER_COUNT_MISMATCH, "当前在线人数不足 2 人，无法开启串烧");
        }

        int capOrdinal = (maxIntensity != null ? maxIntensity : IntensityLevel.WILD).ordinal();
        List<GameDescriptor> byIntensity = byCount.stream()
                .filter(g -> parseIntensityOrdinal(g.intensity()) <= capOrdinal)
                .toList();
        List<GameDescriptor> pool = byIntensity.isEmpty() ? byCount : byIntensity;

        // 1. 优先排除最近刚玩过的 1~2 款避免连续重复
        if (recentGameIds != null && !recentGameIds.isEmpty() && pool.size() > 1) {
            int lookback = Math.min(2, Math.max(1, pool.size() - 1));
            List<String> avoid = recentGameIds.subList(Math.max(0, recentGameIds.size() - lookback), recentGameIds.size());
            List<GameDescriptor> nonRecent = pool.stream()
                    .filter(g -> !avoid.contains(g.id()))
                    .toList();
            if (!nonRecent.isEmpty()) {
                pool = nonRecent;
            }
        }

        // 2. 优先切换不同节奏标签（例如快热场后接轻博弈或熟人互撕）
        if (lastPace != null && pool.size() > 1) {
            List<GameDescriptor> diffPace = pool.stream()
                    .filter(g -> !lastPace.equals(g.pace()))
                    .toList();
            if (!diffPace.isEmpty()) {
                pool = diffPace;
            }
        }

        return pool.get(random.nextInt(pool.size()));
    }

    public Optional<ModifierHook> rollNextModifier(
            List<ModifierHook> availableHooks,
            String previousModifierId,
            RandomGenerator random
    ) {
        if (availableHooks == null || availableHooks.isEmpty()) {
            return Optional.empty();
        }
        List<ModifierHook> candidates = availableHooks;
        if (availableHooks.size() > 1 && previousModifierId != null) {
            List<ModifierHook> diff = availableHooks.stream()
                    .filter(m -> !m.id().equals(previousModifierId))
                    .toList();
            if (!diff.isEmpty()) {
                candidates = diff;
            }
        }
        return Optional.of(candidates.get(random.nextInt(candidates.size())));
    }

    public String rollForbiddenWord(RandomGenerator random) {
        return FORBIDDEN_WORDS.get(random.nextInt(FORBIDDEN_WORDS.size()));
    }

    private static int parseIntensityOrdinal(String name) {
        try {
            return IntensityLevel.valueOf(name).ordinal();
        } catch (Exception ignored) {
            return IntensityLevel.NORMAL.ordinal();
        }
    }
}
