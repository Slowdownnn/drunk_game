package com.tipsy.engine.report;

import com.tipsy.engine.pipeline.DrinkPenaltyEvent;
import com.tipsy.engine.pipeline.PenaltyEntry;
import com.tipsy.engine.pipeline.PenaltyPipeline;
import com.tipsy.engine.pipeline.PenaltyPlan;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 单个房间的实时酒量账本、行为统计与散场封神榜收集器（仅在 RoomActor 串行线程内读写）。
 */
public class RoomReportTracker {

    private static final int MAX_RECENT_LOGS = 20;
    private static final Set<String> SELF_BLOWUP_SOURCES = Set.of("bomb_pass", "greedy_cup", "high_low");

    private final Map<String, MutableStats> playerStats = new HashMap<>();
    private final Deque<PenaltyLogItem> recentLogs = new ArrayDeque<>();
    private int completedRounds = 0;

    public void ensurePlayer(String playerId, String nickname) {
        MutableStats stats = playerStats.computeIfAbsent(playerId, MutableStats::new);
        stats.nickname = nickname;
    }

    public void recordRoundFinished() {
        completedRounds++;
    }

    public void recordItemPlayed(String playerId) {
        MutableStats stats = playerStats.get(playerId);
        if (stats != null) {
            stats.itemsPlayed++;
        }
    }

    public void recordQuestSucceeded(String playerId) {
        MutableStats stats = playerStats.get(playerId);
        if (stats != null) {
            stats.questsSucceeded++;
        }
    }

    public void recordAccuseHit(String playerId) {
        MutableStats stats = playerStats.get(playerId);
        if (stats != null) {
            stats.accuseHits++;
        }
    }

    public Map<String, Double> totalUnitsSnapshot() {
        Map<String, Double> snap = new LinkedHashMap<>();
        playerStats.forEach((pid, s) -> snap.put(pid, roundOneDecimal(s.totalUnits)));
        return Map.copyOf(snap);
    }

    public void recordPenaltyPlan(String gameName, PenaltyPlan plan, Instant timestamp) {
        if (plan == null || plan.entries().isEmpty()) {
            return;
        }
        // 记录原始自爆行为（炸弹引爆、倒酒溢出、高低牌猜错、变绿抢跑）
        for (DrinkPenaltyEvent ev : plan.originEvents()) {
            MutableStats st = playerStats.get(ev.targetPlayerId());
            if (st != null && isSelfBlowup(ev)) {
                st.selfBlowups++;
            }
        }

        for (PenaltyEntry entry : plan.entries()) {
            MutableStats stats = playerStats.computeIfAbsent(entry.playerId(), MutableStats::new);
            if (entry.nickname() != null && !entry.nickname().isBlank()) {
                stats.nickname = entry.nickname();
            }
            stats.totalUnits += entry.units();
            stats.penaltyCount += 1;

            recentLogs.addFirst(new PenaltyLogItem(
                    gameName,
                    entry.playerId(),
                    stats.nickname,
                    entry.units(),
                    entry.reason(),
                    timestamp.toEpochMilli()
            ));
            while (recentLogs.size() > MAX_RECENT_LOGS) {
                recentLogs.removeLast();
            }
        }
    }

    private static boolean isSelfBlowup(DrinkPenaltyEvent ev) {
        if (SELF_BLOWUP_SOURCES.contains(ev.sourceId())) {
            return true;
        }
        return "reaction_light".equals(ev.sourceId()) && ev.reason() != null && ev.reason().contains("抢跑");
    }

    public void reset() {
        for (MutableStats s : playerStats.values()) {
            s.totalUnits = 0.0;
            s.penaltyCount = 0;
            s.itemsPlayed = 0;
            s.questsSucceeded = 0;
            s.accuseHits = 0;
            s.selfBlowups = 0;
        }
        recentLogs.clear();
        completedRounds = 0;
    }

    public ReportView toView() {
        List<LeaderboardRow> leaderboard = playerStats.values().stream()
                .map(s -> new LeaderboardRow(s.playerId, s.nickname, roundOneDecimal(s.totalUnits), s.penaltyCount))
                .sorted(Comparator.comparingDouble(LeaderboardRow::totalUnits).reversed()
                        .thenComparing(Comparator.comparingInt(LeaderboardRow::penaltyCount).reversed()))
                .toList();
        return new ReportView(completedRounds, leaderboard, new ArrayList<>(recentLogs), computeAwards());
    }

    private List<AwardTitle> computeAwards() {
        if (playerStats.isEmpty()) {
            return List.of();
        }
        List<AwardTitle> awards = new ArrayList<>();

        // 1. 千杯背锅王
        playerStats.values().stream()
                .filter(s -> s.totalUnits > 0)
                .max(Comparator.comparingDouble((MutableStats s) -> s.totalUnits).thenComparingInt(s -> s.penaltyCount))
                .ifPresent(s -> awards.add(new AwardTitle(
                        "mvp_drinker",
                        "千杯背锅王",
                        s.playerId,
                        s.nickname,
                        "累计喝掉 " + PenaltyPipeline.formatUnits(roundOneDecimal(s.totalUnits)) + " 杯"
                )));

        // 2. 滴酒不沾老狐狸（需场上最高饮酒量 >= 1.5 杯才触发，避免开局第一轮全员 0 杯误颁）
        double maxUnits = playerStats.values().stream().mapToDouble(s -> s.totalUnits).max().orElse(0.0);
        double minUnits = playerStats.values().stream().mapToDouble(s -> s.totalUnits).min().orElse(0.0);
        if (maxUnits >= 1.5 && playerStats.size() >= 2 && minUnits < maxUnits) {
            // 排除已拿到最高饮酒量的玩家：全员并列最高时同一人不应同时包揽两个互斥称号
            playerStats.values().stream()
                    .filter(s -> s.totalUnits < maxUnits)
                    .min(Comparator.comparingDouble((MutableStats s) -> s.totalUnits).thenComparingInt(s -> s.penaltyCount))
                    .ifPresent(s -> awards.add(new AwardTitle(
                            "sober_fox",
                            "滴酒不沾老狐狸",
                            s.playerId,
                            s.nickname,
                            "全场仅饮 " + PenaltyPipeline.formatUnits(roundOneDecimal(s.totalUnits)) + " 杯"
                    )));
        }

        // 3. 战术阴人大师
        playerStats.values().stream()
                .filter(s -> s.itemsPlayed >= 1)
                .max(Comparator.comparingInt(s -> s.itemsPlayed))
                .ifPresent(s -> awards.add(new AwardTitle(
                        "tactician",
                        "战术阴人大师",
                        s.playerId,
                        s.nickname,
                        "打出道具 " + s.itemsPlayed + " 次"
                )));

        // 4. 潜伏影帝
        playerStats.values().stream()
                .filter(s -> s.questsSucceeded >= 1)
                .max(Comparator.comparingInt(s -> s.questsSucceeded))
                .ifPresent(s -> awards.add(new AwardTitle(
                        "spy_actor",
                        "潜伏影帝",
                        s.playerId,
                        s.nickname,
                        "成功潜伏暗线 " + s.questsSucceeded + " 次"
                )));

        // 5. 酒桌神探
        playerStats.values().stream()
                .filter(s -> s.accuseHits >= 1)
                .max(Comparator.comparingInt(s -> s.accuseHits))
                .ifPresent(s -> awards.add(new AwardTitle(
                        "detective",
                        "酒桌神探",
                        s.playerId,
                        s.nickname,
                        "抓包识破 " + s.accuseHits + " 次"
                )));

        // 6. 人间自爆卡车
        playerStats.values().stream()
                .filter(s -> s.selfBlowups >= 1)
                .max(Comparator.comparingInt(s -> s.selfBlowups))
                .ifPresent(s -> awards.add(new AwardTitle(
                        "self_boom",
                        "人间自爆卡车",
                        s.playerId,
                        s.nickname,
                        "手抖翻车自爆 " + s.selfBlowups + " 次"
                )));

        return List.copyOf(awards);
    }

    private static double roundOneDecimal(double val) {
        return Math.round(val * 10.0) / 10.0;
    }

    private static final class MutableStats {
        final String playerId;
        String nickname = "酒友";
        double totalUnits = 0.0;
        int penaltyCount = 0;
        int itemsPlayed = 0;
        int questsSucceeded = 0;
        int accuseHits = 0;
        int selfBlowups = 0;

        MutableStats(String playerId) {
            this.playerId = playerId;
        }
    }

    public record LeaderboardRow(String playerId, String nickname, double totalUnits, int penaltyCount) {
    }

    public record PenaltyLogItem(
            String gameName,
            String playerId,
            String nickname,
            double units,
            String reason,
            long timestampMs
    ) {
    }

    public record AwardTitle(
            String badgeKey,
            String title,
            String playerId,
            String nickname,
            String detail
    ) {
    }

    public record ReportView(
            int completedRounds,
            List<LeaderboardRow> leaderboard,
            List<PenaltyLogItem> recentPenalties,
            List<AwardTitle> awards
    ) {
    }
}
