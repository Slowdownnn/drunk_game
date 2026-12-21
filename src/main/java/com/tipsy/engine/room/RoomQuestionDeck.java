package com.tipsy.engine.room;

import com.tipsy.engine.common.ErrorCode;
import com.tipsy.engine.common.TipsyException;
import com.tipsy.engine.spi.QuestionSupplier;
import com.tipsy.engine.storage.PromptLibraryService;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * 房间级题库管理器：
 * 1. 优先弹出酒友现场匿名投递的“熟人专属题”；
 * 2. 系统内置题库采用洗牌不放回抽签，整场不重复，抽空一轮才重新洗牌。
 */
public class RoomQuestionDeck implements QuestionSupplier {

    public static final String CAT_SHADY_VOTE = "SHADY_VOTE";
    public static final String CAT_BOMB_PASS = "BOMB_PASS";
    public static final String CAT_TEAM_SYNC = "TEAM_SYNC";
    public static final String CAT_SILENT_ACTOR = "SILENT_ACTOR";

    private final RandomGenerator random;
    private final PromptLibraryService promptLibrary;
    private final Map<String, Deque<String>> customQueues = new HashMap<>();
    private final Map<String, Deque<String>> shuffledBuiltIns = new HashMap<>();
    private final Map<String, Set<String>> recentCustomDedup = new HashMap<>();
    private final Map<String, Set<String>> usedPersistentPrompts = new HashMap<>();
    private String activePackCode = PromptLibraryService.PACK_CLASSIC;
    private int totalCustomQueued = 0;

    public RoomQuestionDeck(RandomGenerator random) {
        this(random, null);
    }

    public RoomQuestionDeck(RandomGenerator random, PromptLibraryService promptLibrary) {
        this.random = random;
        this.promptLibrary = promptLibrary;
    }

    public String activePackCode() {
        return activePackCode;
    }

    public String setPackCode(String packCode) {
        String normalized = promptLibrary != null
                ? promptLibrary.normalizePackCode(packCode)
                : (packCode == null || packCode.isBlank() ? PromptLibraryService.PACK_CLASSIC : packCode.trim().toUpperCase());
        if (!normalized.equals(this.activePackCode)) {
            this.activePackCode = normalized;
            this.shuffledBuiltIns.clear();
        }
        return this.activePackCode;
    }

    public void submitCustomPrompt(String category, String rawText) {
        String cat = normalizeCategory(category);
        String clean = rawText == null ? "" : rawText.trim();
        if (clean.length() < 3 || clean.length() > 60) {
            throw new TipsyException(ErrorCode.BAD_PROTOCOL, "投稿题目请控制在 3~60 个字之间");
        }
        if (CAT_TEAM_SYNC.equals(cat) && !clean.contains("/") && !clean.contains("vs") && !clean.contains("VS")) {
            throw new TipsyException(ErrorCode.BAD_PROTOCOL, "红蓝默契题请用 / 分隔两个选项，例如：吃火锅 / 吃烧烤");
        }
        Set<String> dedup = recentCustomDedup.computeIfAbsent(cat, k -> new HashSet<>());
        if (!dedup.add(clean)) {
            throw new TipsyException(ErrorCode.INVALID_GAME_ACTION, "这道题已经有人投过啦");
        }
        customQueues.computeIfAbsent(cat, k -> new ArrayDeque<>()).addLast(clean);
        totalCustomQueued++;
    }

    public int pendingCustomCount() {
        return customQueues.values().stream().mapToInt(Deque::size).sum();
    }

    public int totalCustomSubmitted() {
        return totalCustomQueued;
    }

    @Override
    public PickedPrompt nextPrompt(String category, List<String> builtInPool) {
        String cat = normalizeCategory(category);
        Deque<String> customQ = customQueues.get(cat);
        if (customQ != null && !customQ.isEmpty()) {
            String picked = customQ.pollFirst();
            // 现场投稿题同样计入"已抽用过"集合：persist 投稿会同时进 H2 永久题库，
            // 不标记的话下一局会从题库立刻重复抽中同一条
            usedPersistentPrompts.computeIfAbsent(cat, k -> new HashSet<>()).add(picked);
            return new PickedPrompt(picked, true);
        }

        // 优先从 H2 持久化自定义题库中不放回抽取
        if (promptLibrary != null) {
            List<String> persisted = promptLibrary.listCustomTextsByCategory(cat);
            if (!persisted.isEmpty()) {
                Set<String> used = usedPersistentPrompts.computeIfAbsent(cat, k -> new HashSet<>());
                List<String> unused = persisted.stream().filter(t -> !used.contains(t)).toList();
                if (!unused.isEmpty()) {
                    String picked = unused.get(random.nextInt(unused.size()));
                    used.add(picked);
                    return new PickedPrompt(picked, true);
                }
            }
        }

        Deque<String> deck = shuffledBuiltIns.computeIfAbsent(cat, k -> new ArrayDeque<>());
        if (deck.isEmpty()) {
            List<String> source = builtInPool;
            if (promptLibrary != null && !PromptLibraryService.PACK_CLASSIC.equals(activePackCode)) {
                List<String> packPool = promptLibrary.getPackPrompts(activePackCode, cat);
                if (!packPool.isEmpty()) {
                    source = packPool;
                }
            }
            List<String> copy = new ArrayList<>(source);
            Collections.shuffle(copy, new Random(random.nextLong()));
            deck.addAll(copy);
        }
        return new PickedPrompt(deck.pollFirst(), false);
    }

    public static String normalizeCategory(String raw) {
        if (raw == null) {
            return CAT_SHADY_VOTE;
        }
        String u = raw.trim().toUpperCase();
        return switch (u) {
            case CAT_BOMB_PASS -> CAT_BOMB_PASS;
            case CAT_TEAM_SYNC -> CAT_TEAM_SYNC;
            case CAT_SILENT_ACTOR -> CAT_SILENT_ACTOR;
            default -> CAT_SHADY_VOTE;
        };
    }
}
