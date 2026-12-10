package io.github.rock.yichen.pay.app.webhook;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.webhook.sent-retention-days=7",
            "yichen.webhook.dead-retention-days=30",
            "yichen.webhook.pending-retention-days=30",
            "yichen.webhook.poll-interval-ms=3600000",
            "yichen.webhook.initial-delay-ms=3600000",
            "yichen.webhook.cleanup-interval-ms=3600000",
            "yichen.webhook.cleanup-initial-delay-ms=3600000"
        })
@Testcontainers
@Execution(ExecutionMode.SAME_THREAD)
class OutboxCleanupIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private OutboxCleanupScheduler cleanup;

    @Autowired
    private WebhookProperties properties;

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void reset() {
        jdbc.sql("DELETE FROM outbox_event").update();
        properties.setSentRetentionDays(7);
        properties.setDeadRetentionDays(30);
        properties.setPendingRetentionDays(30);
    }

    @Test
    @DisplayName("超过保留天数的 SENT / DEAD / PENDING 事件被清理，近期事件保留")
    void purgesExpiredEventsAndKeepsRecent() {
        insert("EV-SENT-OLD", "SENT", Instant.now().minus(8, ChronoUnit.DAYS));
        insert("EV-SENT-NEW", "SENT", Instant.now().minus(1, ChronoUnit.DAYS));
        insert("EV-DEAD-OLD", "DEAD", Instant.now().minus(31, ChronoUnit.DAYS));
        insert("EV-PENDING-OLD", "PENDING", Instant.now().minus(31, ChronoUnit.DAYS));
        insert("EV-PENDING-NEW", "PENDING", Instant.now().minus(1, ChronoUnit.DAYS));

        assertEquals(3, cleanup.cleanupOnce());

        assertEquals(0, count("EV-SENT-OLD"));
        assertEquals(1, count("EV-SENT-NEW"));
        assertEquals(0, count("EV-DEAD-OLD"));
        assertEquals(0, count("EV-PENDING-OLD"));
        assertEquals(1, count("EV-PENDING-NEW"));
    }

    @Test
    @DisplayName("保留天数为 0 时不清理该状态事件")
    void zeroRetentionDisablesPurge() {
        properties.setPendingRetentionDays(0);
        insert("EV-PENDING-OLD", "PENDING", Instant.now().minus(365, ChronoUnit.DAYS));
        insert("EV-SENT-OLD", "SENT", Instant.now().minus(8, ChronoUnit.DAYS));

        assertEquals(1, cleanup.cleanupOnce());
        assertEquals(1, count("EV-PENDING-OLD"));
        assertEquals(0, count("EV-SENT-OLD"));
    }

    @Test
    @DisplayName("重复清理不会误删保留期内事件")
    void repeatedCleanupIsIdempotent() {
        insert("EV-SENT-NEW", "SENT", Instant.now().minus(1, ChronoUnit.DAYS));

        assertEquals(0, cleanup.cleanupOnce());
        assertEquals(0, cleanup.cleanupOnce());
        assertEquals(1, count("EV-SENT-NEW"));
    }

    private void insert(String id, String status, Instant createdAt) {
        jdbc.sql(
                        """
                        INSERT INTO outbox_event (
                            id, aggregate_type, aggregate_id, event_type, payload_json,
                            status, attempts, next_attempt_at, created_at)
                        VALUES (:id, 'PAYMENT', :id, 'payment.succeeded', '{}',
                                :status, 0, :createdAt, :createdAt)
                        """)
                .param("id", id)
                .param("status", status)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }

    private int count(String id) {
        return jdbc.sql("SELECT COUNT(*) FROM outbox_event WHERE id = :id")
                .param("id", id)
                .query(Integer.class)
                .single();
    }
}
