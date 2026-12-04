package io.github.rock.yichen.pay.app.infrastructure.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.rock.yichen.pay.core.port.OutboxPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public class JdbcOutboxRepository implements OutboxPort {

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public JdbcOutboxRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public void append(OutboxMessage message) {
        String payload = serialize(message);
        jdbc.sql("""
                        INSERT INTO outbox_event (
                            id, aggregate_type, aggregate_id, event_type, payload_json,
                            status, attempts, next_attempt_at, created_at)
                        VALUES (
                            :id, :aggregateType, :aggregateId, :eventType, :payload,
                            'PENDING', 0, :nextAttemptAt, :createdAt)
                        ON CONFLICT (aggregate_type, aggregate_id, event_type) DO NOTHING
                        """)
                .param("id", message.id())
                .param("aggregateType", message.aggregateType())
                .param("aggregateId", message.aggregateId())
                .param("eventType", message.eventType())
                .param("payload", payload)
                .param("nextAttemptAt", Timestamp.from(message.occurredAt()))
                .param("createdAt", Timestamp.from(message.occurredAt()))
                .update();
    }

    /** 取到期且仍待投递的事件，按创建时间排序。 */
    public List<OutboxRecord> findDue(Instant now, int limit) {
        return jdbc.sql("""
                        SELECT * FROM outbox_event
                        WHERE status = 'PENDING' AND next_attempt_at <= :now
                        ORDER BY created_at
                        LIMIT :limit
                        """)
                .param("now", Timestamp.from(now))
                .param("limit", limit)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    /** 抢占事件：只有仍为 PENDING 的事件能成功置为 SENDING，避免多实例重复发送。 */
    public boolean claim(String id) {
        return jdbc.sql("""
                        UPDATE outbox_event
                        SET status = 'SENDING', attempts = attempts + 1
                        WHERE id = :id AND status = 'PENDING'
                        """)
                .param("id", id)
                .update() == 1;
    }

    public void markSent(String id, Instant now) {
        jdbc.sql("""
                        UPDATE outbox_event
                        SET status = 'SENT', sent_at = :now, last_error = NULL
                        WHERE id = :id
                        """)
                .param("id", id)
                .param("now", Timestamp.from(now))
                .update();
    }

    public void markRetry(String id, Instant nextAttemptAt, String error) {
        jdbc.sql("""
                        UPDATE outbox_event
                        SET status = 'PENDING', next_attempt_at = :nextAttemptAt, last_error = :error
                        WHERE id = :id
                        """)
                .param("id", id)
                .param("nextAttemptAt", Timestamp.from(nextAttemptAt))
                .param("error", error)
                .update();
    }

    public void markDead(String id, String error) {
        jdbc.sql("""
                        UPDATE outbox_event
                        SET status = 'DEAD', last_error = :error
                        WHERE id = :id
                        """)
                .param("id", id)
                .param("error", error)
                .update();
    }

    public Optional<OutboxRecord> findById(String id) {
        return jdbc.sql("SELECT * FROM outbox_event WHERE id = :id")
                .param("id", id)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    private String serialize(OutboxMessage message) {
        try {
            return json.writeValueAsString(message.payload());
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Outbox 事件序列化失败: " + message.id(), ex);
        }
    }

    private OutboxRecord map(ResultSet rs) throws SQLException {
        Timestamp sentAt = rs.getTimestamp("sent_at");
        return new OutboxRecord(
                rs.getString("id"),
                rs.getString("aggregate_type"),
                rs.getString("aggregate_id"),
                rs.getString("event_type"),
                rs.getString("payload_json"),
                rs.getString("status"),
                rs.getInt("attempts"),
                rs.getTimestamp("next_attempt_at").toInstant(),
                rs.getString("last_error"),
                rs.getTimestamp("created_at").toInstant(),
                sentAt == null ? null : sentAt.toInstant());
    }

    public record OutboxRecord(String id, String aggregateType, String aggregateId, String eventType,
                               String payloadJson, String status, int attempts, Instant nextAttemptAt,
                               String lastError, Instant createdAt, Instant sentAt) {
    }
}
