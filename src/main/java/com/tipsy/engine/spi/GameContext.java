package com.tipsy.engine.spi;

import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

public record GameContext(
        String roomCode,
        int roundNumber,
        Map<String, Object> options,
        RandomGenerator random,
        QuestionSupplier questionSupplier
) {
    public GameContext(String roomCode, int roundNumber, Map<String, Object> options, RandomGenerator random) {
        this(roomCode, roundNumber, options, random, null);
    }

    public GameContext {
        options = options == null ? Map.of() : Map.copyOf(options);
    }

    public String optionString(String key, String defaultVal) {
        Object val = options.get(key);
        return val == null ? defaultVal : String.valueOf(val);
    }

    public QuestionSupplier.PickedPrompt drawPrompt(String category, List<String> builtInPool) {
        if (questionSupplier != null) {
            return questionSupplier.nextPrompt(category, builtInPool);
        }
        String text = builtInPool.get(random.nextInt(builtInPool.size()));
        return new QuestionSupplier.PickedPrompt(text, false);
    }
}
