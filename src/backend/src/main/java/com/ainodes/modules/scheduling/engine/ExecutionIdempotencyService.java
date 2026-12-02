package com.ainodes.modules.scheduling.engine;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class ExecutionIdempotencyService {
    private final JdbcTemplate jdbc;
    @Value("${execution.node-timeout-seconds:1800}") private int staleSeconds;

    public ExecutionIdempotencyService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public boolean claim(String eventId, String nodeId, String consumerId) {
        List<String> claimed = jdbc.query("""
            INSERT INTO consumed_execution_events
                (event_id, node_id, status, consumer_id, attempts, created_at, updated_at)
            VALUES (?, ?, 'PROCESSING', ?, 1, now(), now())
            ON CONFLICT (event_id) DO UPDATE SET
                status = 'PROCESSING', consumer_id = EXCLUDED.consumer_id,
                attempts = consumed_execution_events.attempts + 1, updated_at = now(), last_error = NULL
            WHERE consumed_execution_events.status = 'FAILED'
               OR (consumed_execution_events.status = 'PROCESSING'
                   AND consumed_execution_events.updated_at < now() - (? * interval '1 second'))
            RETURNING event_id
            """, (rs, rowNum) -> rs.getString(1), eventId, nodeId, consumerId, Math.max(60, staleSeconds));
        return !claimed.isEmpty();
    }

    public boolean isCompleted(String eventId) {
        Integer count = jdbc.queryForObject(
            "SELECT count(*) FROM consumed_execution_events WHERE event_id = ? AND status = 'COMPLETED'",
            Integer.class, eventId);
        return count != null && count > 0;
    }

    public void complete(String eventId) {
        jdbc.update("UPDATE consumed_execution_events SET status='COMPLETED', updated_at=now() WHERE event_id=?", eventId);
    }

    public void fail(String eventId, String error) {
        jdbc.update("UPDATE consumed_execution_events SET status='FAILED', last_error=?, updated_at=now() WHERE event_id=?",
            shortText(error), eventId);
    }

    public int attempts(String eventId) {
        List<Integer> attempts = jdbc.query(
            "SELECT attempts FROM consumed_execution_events WHERE event_id=?",
            (rs, rowNum) -> rs.getInt(1), eventId);
        return attempts.isEmpty() ? 0 : attempts.get(0);
    }

    private String shortText(String value) {
        if (value == null) return "unknown";
        return value.length() <= 2000 ? value : value.substring(0, 2000);
    }
}
