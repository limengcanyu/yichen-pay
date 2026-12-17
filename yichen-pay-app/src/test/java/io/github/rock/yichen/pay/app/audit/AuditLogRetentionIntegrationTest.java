package io.github.rock.yichen.pay.app.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
            "yichen.audit.retention.days=180",
            "yichen.audit.retention.batch-size=2",
            "yichen.audit.retention.max-batches=10"
        })
@Testcontainers
class AuditLogRetentionIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private AuditLogRetentionJob job;

    @Autowired
    private AuditLogRepository repository;

    @Autowired
    private MeterRegistry registry;

    @Autowired
    private Clock clock;

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void clean() {
        jdbc.sql("DELETE FROM audit_log").update();
    }

    @Test
    @DisplayName("超过保留期的记录按批删除，保留期内记录不受影响")
    void purgesExpiredEntriesInBatches() {
        Instant now = clock.instant();
        for (int i = 0; i < 5; i++) {
            insert("OLD-" + i, now.minus(Duration.ofDays(200)));
        }
        insert("NEW-1", now.minus(Duration.ofDays(1)));
        insert("NEW-2", now.minus(Duration.ofHours(1)));

        AuditLogRetentionJob.PurgeResult result = job.runOnce();

        assertEquals(5, result.deleted());
        assertEquals(3, result.batches(), "5 行按每批 2 行应分 3 批删除");
        assertEquals(0, count("OLD-%"));
        assertEquals(2, count("NEW-%"));
        assertEquals(5.0, registry.get("yichen.audit.purged").counter().count());
    }

    @Test
    @DisplayName("没有过期记录时不做任何删除")
    void keepsEverythingWhenNothingExpired() {
        insert("NEW-1", clock.instant().minus(Duration.ofDays(30)));

        AuditLogRetentionJob.PurgeResult result = job.runOnce();

        assertEquals(0, result.deleted());
        assertEquals(0, result.batches());
        assertEquals(1, count("NEW-%"));
    }

    @Test
    @DisplayName("保留天数小于等于 0 时永久保留，不删除任何记录")
    void nonPositiveRetentionKeepsEverything() {
        insert("OLD-1", clock.instant().minus(Duration.ofDays(1000)));
        AuditLogRetentionJob unlimited = new AuditLogRetentionJob(repository, registry, clock, 0, 2, 10);

        AuditLogRetentionJob.PurgeResult result = unlimited.runOnce();

        assertNull(result.cutoff());
        assertEquals(0, result.deleted());
        assertTrue(count("OLD-%") > 0);
    }

    private void insert(String actor, Instant createdAt) {
        jdbc.sql(
                        """
                        INSERT INTO audit_log (actor, action, target_type, target_id, merchant_id,
                                               detail, created_at)
                        VALUES (:actor, 'TEST', 'MERCHANT', 'MRC-1', 'MRC-1', '', :createdAt)
                        """)
                .param("actor", actor)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }

    private int count(String actorLike) {
        return jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE actor LIKE :actor")
                .param("actor", actorLike)
                .query(Integer.class)
                .single();
    }
}
