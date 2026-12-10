package com.monitoring.notificationservice.history;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Чтение очереди доставки для истории уведомлений пользователя.
 *
 * Сырой текст ошибки (last_error) отсюда НЕ читается: в нём бывают адреса внутренних сервисов и
 * детали сокетов. Хватает признака "ошибка была" (has_error).
 */
@Repository
public class DeliveryHistoryRepository {

    public record Row(long seq, UUID id, String channelType, String eventType, String targetUrl, String details,
                      Instant occurredAt, Instant createdAt, Instant finishedAt, String status, int attempts,
                      boolean hasError, Instant nextAttemptAt) {
    }

    private final JdbcTemplate jdbcTemplate;

    public DeliveryHistoryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Записи пользователя от новых к старым. Страницы листаются курсором (seq строго меньше
     * последнего показанного), а не номером страницы: строки добавляются постоянно, и со
     * смещением (OFFSET) вставка новой записи сдвинула бы страницы: появились бы дубли и пропуски.
     * Все значения, пришедшие из запроса, передаются параметрами.
     */
    public List<Row> findPage(UUID userId, String status, String channelType, Long beforeSeq, int limit) {
        StringBuilder sql = new StringBuilder("""
            SELECT seq, id, channel_type, event_type, target_url, details, occurred_at, created_at,
                   finished_at, status, attempts, (last_error IS NOT NULL) AS has_error, next_attempt_at
            FROM notification_delivery
            WHERE user_id = ?
            """);
        List<Object> arguments = new ArrayList<>();
        arguments.add(userId);

        if (status != null) {
            sql.append(" AND status = ?");
            arguments.add(status);
        }
        if (channelType != null) {
            sql.append(" AND channel_type = ?");
            arguments.add(channelType);
        }
        if (beforeSeq != null) {
            sql.append(" AND seq < ?");
            arguments.add(beforeSeq);
        }
        sql.append(" ORDER BY seq DESC LIMIT ?");
        arguments.add(limit);

        return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> new Row(
            rs.getLong("seq"),
            UUID.fromString(rs.getString("id")),
            rs.getString("channel_type"),
            rs.getString("event_type"),
            rs.getString("target_url"),
            rs.getString("details"),
            rs.getTimestamp("occurred_at").toInstant(),
            rs.getTimestamp("created_at").toInstant(),
            instantOrNull(rs.getTimestamp("finished_at")),
            rs.getString("status"),
            rs.getInt("attempts"),
            rs.getBoolean("has_error"),
            rs.getTimestamp("next_attempt_at").toInstant()
        ), arguments.toArray());
    }

    private static Instant instantOrNull(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
