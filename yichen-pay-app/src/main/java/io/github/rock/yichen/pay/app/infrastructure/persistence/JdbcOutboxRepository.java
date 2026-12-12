package io.github.rock.yichen.pay.app.infrastructure.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.rock.yichen.pay.core.port.OutboxPort;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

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
        jdbc.sql(
                        """
                        INSERT INTO outbox_event (
                            id, aggregate_type, aggregate_id, event_type, merchant_id, payload_json,
                            status, attempts, next_attempt_at, created_at)
                        VALUES (
                            :id, :aggregateType, :aggregateId, :eventType, :merchantId, :payload,
                            'PENDING', 0, :nextAttemptAt, :createdAt)
                        ON CONFLICT (aggregate_type, aggregate_id, event_type) DO NOTHING
                        """)
                .param("id", message.id())
                .param("aggregateType", message.aggregateType())
                .param("aggregateId", message.aggregateId())
                .param("eventType", message.eventType())
                .param("merchantId", message.merchantId())
                .param("payload", payload)
                .param("nextAttemptAt", Timestamp.from(message.occurredAt()))
                .param("createdAt", Timestamp.from(message.occurredAt()))
                .update();
    }

    /**
     * 取到期且可投递的事件，按创建时间排序。
     * 全局端点可用时所有事件都可投递；否则只取配置了可用商户 Webhook 的事件，
     * 避免大量未配置商户的事件长期占据批次、阻塞后续可投递事件。
     */
    public List<OutboxRecord> findDueDeliverable(Instant now, int limit, boolean globalAvailable) {
        return jdbc.sql(
                        """
                        SELECT o.* FROM outbox_event o
                        WHERE o.status = 'PENDING' AND o.next_attempt_at <= :now
                          AND (
                            :globalAvailable = TRUE
                            OR EXISTS (
                                SELECT 1 FROM merchant_webhook_config c
                                WHERE c.merchant_id = o.merchant_id
                                  AND c.enabled = TRUE
                                  AND c.endpoint <> ''
                                  AND c.secret <> ''
                            )
                          )
                        ORDER BY o.created_at
                        LIMIT :limit
                        """)
                .param("now", Timestamp.from(now))
                .param("globalAvailable", globalAvailable)
                .param("limit", limit)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    /** 抢占事件：只有仍为 PENDING 的事件能成功置为 SENDING，避免多实例重复发送。 */
    public boolean claim(String id, Instant now) {
        return jdbc.sql(
                                """
                        UPDATE outbox_event
                        SET status = 'SENDING', attempts = attempts + 1, claimed_at = :now
                        WHERE id = :id AND status = 'PENDING'
                        """)
                        .param("id", id)
                        .param("now", Timestamp.from(now))
                        .update()
                == 1;
    }

    /**
     * 回收崩溃后卡在 SENDING 的事件。只回收抢占时间早于阈值的记录，避免误伤正在投递的事件；
     * V5 之前的遗留事件没有 claimed_at，一并视为超时。
     */
    public int reclaimStaleSending(Instant claimedBefore, Instant now) {
        return jdbc.sql(
                        """
                        UPDATE outbox_event
                        SET status = 'PENDING',
                            next_attempt_at = :now,
                            claimed_at = NULL,
                            last_error = 'SENDING 超时，已回收重试'
                        WHERE status = 'SENDING'
                          AND (claimed_at IS NULL OR claimed_at < :claimedBefore)
                        """)
                .param("now", Timestamp.from(now))
                .param("claimedBefore", Timestamp.from(claimedBefore))
                .update();
    }

    /** 暂缓未配置投递端点的事件，避免阻塞后续可投递事件；不计入投递次数。 */
    public void postpone(String id, Instant nextAttemptAt, String reason) {
        jdbc.sql(
                        """
                        UPDATE outbox_event
                        SET next_attempt_at = :nextAttemptAt, last_error = :reason
                        WHERE id = :id AND status = 'PENDING'
                        """)
                .param("nextAttemptAt", Timestamp.from(nextAttemptAt))
                .param("reason", reason)
                .param("id", id)
                .update();
    }

    public void markSent(String id, Instant now) {
        jdbc.sql(
                        """
                        UPDATE outbox_event
                        SET status = 'SENT', sent_at = :now, claimed_at = NULL, last_error = NULL
                        WHERE id = :id
                        """)
                .param("id", id)
                .param("now", Timestamp.from(now))
                .update();
    }

    public void markRetry(String id, Instant nextAttemptAt, String error) {
        jdbc.sql(
                        """
                        UPDATE outbox_event
                        SET status = 'PENDING', next_attempt_at = :nextAttemptAt,
                            claimed_at = NULL, last_error = :error
                        WHERE id = :id
                        """)
                .param("id", id)
                .param("nextAttemptAt", Timestamp.from(nextAttemptAt))
                .param("error", error)
                .update();
    }

    public void markDead(String id, String error) {
        jdbc.sql(
                        """
                        UPDATE outbox_event
                        SET status = 'DEAD', claimed_at = NULL, last_error = :error
                        WHERE id = :id
                        """)
                .param("id", id)
                .param("error", error)
                .update();
    }

    /**
     * 手动重试死信：仅 DEAD 事件可重置为待投递，清零尝试次数并立刻到期。
     * 保留 last_error 便于对照上次失败原因，投递成功后由 markSent 清除。
     */
    public boolean requeueDead(String id, Instant now) {
        return jdbc.sql(
                                """
                                UPDATE outbox_event
                                SET status = 'PENDING', attempts = 0, next_attempt_at = :now, claimed_at = NULL
                                WHERE id = :id AND status = 'DEAD'
                                """)
                        .param("id", id)
                        .param("now", Timestamp.from(now))
                        .update()
                == 1;
    }

    /** 删除指定状态且创建时间早于阈值的事件，返回删除条数，供保留策略清理使用。 */
    public int deleteOlderThan(String status, Instant createdBefore) {
        return jdbc.sql(
                        """
                        DELETE FROM outbox_event
                        WHERE status = :status AND created_at < :createdBefore
                        """)
                .param("status", status)
                .param("createdBefore", Timestamp.from(createdBefore))
                .update();
    }

    /** 指定状态的事件数量，供指标采集使用。 */
    public long countByStatus(String status) {
        return jdbc.sql("SELECT COUNT(*) FROM outbox_event WHERE status = :status")
                .param("status", status)
                .query(Long.class)
                .single();
    }

    /** 最老 PENDING 事件的创建时间；没有 PENDING 事件时为空。 */
    public Optional<Instant> oldestPendingCreatedAt() {
        return jdbc.sql(
                        """
                        SELECT created_at FROM outbox_event
                        WHERE status = 'PENDING'
                        ORDER BY created_at
                        LIMIT 1
                        """)
                .query((rs, rowNum) -> rs.getTimestamp("created_at").toInstant())
                .optional();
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
                rs.getString("merchant_id"),
                rs.getString("payload_json"),
                rs.getString("status"),
                rs.getInt("attempts"),
                rs.getTimestamp("next_attempt_at").toInstant(),
                rs.getString("last_error"),
                rs.getTimestamp("created_at").toInstant(),
                sentAt == null ? null : sentAt.toInstant());
    }

    public record OutboxRecord(
            String id,
            String aggregateType,
            String aggregateId,
            String eventType,
            String merchantId,
            String payloadJson,
            String status,
            int attempts,
            Instant nextAttemptAt,
            String lastError,
            Instant createdAt,
            Instant sentAt) {}
}
