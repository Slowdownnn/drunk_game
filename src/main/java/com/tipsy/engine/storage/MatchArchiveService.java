package com.tipsy.engine.storage;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tipsy.engine.common.ErrorCode;
import com.tipsy.engine.common.TipsyException;
import com.tipsy.engine.report.RoomReportTracker;
import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/**
 * 散场《今晚微醺战报》H2 持久化归档服务，支持随时回看历史酒局战绩。
 */
@Service
public class MatchArchiveService {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public MatchArchiveService(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    public void initSchema() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS match_archives (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    room_code VARCHAR(16) NOT NULL,
                    completed_rounds INT NOT NULL,
                    total_cups DOUBLE NOT NULL,
                    player_count INT NOT NULL,
                    mvp_nickname VARCHAR(32) NOT NULL,
                    report_json CLOB NOT NULL,
                    created_at TIMESTAMP NOT NULL
                )
                """);
    }

    public ArchiveSummaryDto archiveReport(String roomCode, RoomReportTracker.ReportView report, Instant now) {
        if (report == null || (report.completedRounds() <= 0 && report.recentPenalties().isEmpty())) {
            throw new TipsyException(ErrorCode.INVALID_STAGE, "本场还没有已完成的对局记录，玩几局再来归档吧");
        }
        double totalCups = Math.round(report.leaderboard().stream()
                .mapToDouble(RoomReportTracker.LeaderboardRow::totalUnits)
                .sum() * 10.0) / 10.0;
        int playerCount = report.leaderboard().size();
        String mvp = report.leaderboard().stream()
                .filter(r -> r.totalUnits() > 0)
                .findFirst()
                .map(RoomReportTracker.LeaderboardRow::nickname)
                .orElse("全员清醒");

        final String json;
        try {
            json = objectMapper.writeValueAsString(report);
        } catch (Exception ex) {
            throw new TipsyException(ErrorCode.INTERNAL_ERROR, "战报序列化失败");
        }

        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement(
                    """
                    INSERT INTO match_archives (room_code, completed_rounds, total_cups, player_count, mvp_nickname, report_json, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """,
                    Statement.RETURN_GENERATED_KEYS
            );
            ps.setString(1, roomCode);
            ps.setInt(2, report.completedRounds());
            ps.setDouble(3, totalCups);
            ps.setInt(4, playerCount);
            ps.setString(5, mvp);
            ps.setString(6, json);
            ps.setTimestamp(7, Timestamp.from(now));
            return ps;
        }, keyHolder);

        long id = keyHolder.getKey() != null ? keyHolder.getKey().longValue() : 0L;
        return new ArchiveSummaryDto(id, roomCode, report.completedRounds(), totalCups, playerCount, mvp, now.toEpochMilli());
    }

    public List<ArchiveSummaryDto> listRecentArchives(int limit) {
        int safeLimit = Math.clamp(limit, 1, 50);
        return jdbc.query(
                """
                SELECT id, room_code, completed_rounds, total_cups, player_count, mvp_nickname, created_at
                FROM match_archives ORDER BY id DESC LIMIT ?
                """,
                (rs, rowNum) -> new ArchiveSummaryDto(
                        rs.getLong("id"),
                        rs.getString("room_code"),
                        rs.getInt("completed_rounds"),
                        rs.getDouble("total_cups"),
                        rs.getInt("player_count"),
                        rs.getString("mvp_nickname"),
                        rs.getTimestamp("created_at").toInstant().toEpochMilli()
                ),
                safeLimit
        );
    }

    public ArchiveDetailDto getArchiveDetail(long id) {
        List<ArchiveDetailDto> rows = jdbc.query(
                """
                SELECT id, room_code, completed_rounds, total_cups, player_count, mvp_nickname, report_json, created_at
                FROM match_archives WHERE id = ?
                """,
                (rs, rowNum) -> {
                    RoomReportTracker.ReportView report;
                    try {
                        report = objectMapper.readValue(rs.getString("report_json"), RoomReportTracker.ReportView.class);
                    } catch (Exception ex) {
                        throw new TipsyException(ErrorCode.INTERNAL_ERROR, "战报反序列化失败");
                    }
                    return new ArchiveDetailDto(
                            rs.getLong("id"),
                            rs.getString("room_code"),
                            rs.getInt("completed_rounds"),
                            rs.getDouble("total_cups"),
                            rs.getInt("player_count"),
                            rs.getString("mvp_nickname"),
                            rs.getTimestamp("created_at").toInstant().toEpochMilli(),
                            report
                    );
                },
                id
        );
        if (rows.isEmpty()) {
            throw new TipsyException(ErrorCode.ROOM_NOT_FOUND, "未找到该场历史战报");
        }
        return rows.getFirst();
    }

    public record ArchiveSummaryDto(
            long id,
            String roomCode,
            int completedRounds,
            double totalCups,
            int playerCount,
            String mvpNickname,
            long createdAtMs
    ) {
    }

    public record ArchiveDetailDto(
            long id,
            String roomCode,
            int completedRounds,
            double totalCups,
            int playerCount,
            String mvpNickname,
            long createdAtMs,
            RoomReportTracker.ReportView report
    ) {
    }
}
