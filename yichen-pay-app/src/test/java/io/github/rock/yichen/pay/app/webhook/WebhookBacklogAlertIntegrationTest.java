package io.github.rock.yichen.pay.app.webhook;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Instant;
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

/** 积压告警：DEAD 数量与最老 PENDING 等待时间达到阈值时告警，恢复后复位且只在切换时计数。 */
@SpringBootTest(
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.webhook.poll-interval-ms=3600000",
            "yichen.webhook.initial-delay-ms=3600000",
            "yichen.webhook.cleanup-interval-ms=3600000",
            "yichen.webhook.cleanup-initial-delay-ms=3600000",
            "yichen.webhook.alert-interval-ms=3600000",
            "yichen.webhook.alert-initial-delay-ms=3600000"
        })
@Testcontainers
@Execution(ExecutionMode.SAME_THREAD)
class WebhookBacklogAlertIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private WebhookBacklogMonitor monitor;

    @Autowired
    private WebhookProperties properties;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private MeterRegistry registry;

    @BeforeEach
    void reset() {
        jdbc.sql("DELETE FROM outbox_event").update();
        properties.setAlertPendingSeconds(60);
        properties.setAlertDeadThreshold(2);
        // 清空事件后先检查一次，确保上一个用例的告警状态已复位
        monitor.checkOnce();
    }

    @Test
    @DisplayName("无积压时不告警且指标为 0")
    void noBacklogNoAlert() {
        WebhookBacklogMonitor.BacklogStatus status = monitor.checkOnce();

        assertFalse(status.alerting());
        assertEquals(0, status.pending());
        assertEquals(0, status.dead());
        assertEquals(0, status.oldestPendingSeconds());
        assertEquals(0.0, alertingGauge());
    }

    @Test
    @DisplayName("DEAD 数量达到阈值告警，持续期间不重复计数")
    void deadThresholdAlertsOnlyOnTransition() {
        insert("EV-ALERT-DEAD-1", "DEAD", Instant.now().minusSeconds(5));
        insert("EV-ALERT-DEAD-2", "DEAD", Instant.now().minusSeconds(5));
        double before = alertCount();

        WebhookBacklogMonitor.BacklogStatus first = monitor.checkOnce();
        assertTrue(first.alerting());
        assertEquals(2, first.dead());
        assertEquals(1.0, alertingGauge());
        assertEquals(before + 1, alertCount());

        WebhookBacklogMonitor.BacklogStatus second = monitor.checkOnce();
        assertTrue(second.alerting());
        assertEquals(before + 1, alertCount());
    }

    @Test
    @DisplayName("最老 PENDING 超过等待阈值告警，积压清除后复位")
    void pendingAgeAlertsAndRecovers() {
        insert("EV-ALERT-PENDING", "PENDING", Instant.now().minusSeconds(120));

        WebhookBacklogMonitor.BacklogStatus alerting = monitor.checkOnce();
        assertTrue(alerting.alerting());
        assertTrue(alerting.oldestPendingSeconds() >= 100);
        assertEquals(1.0, alertingGauge());

        jdbc.sql("DELETE FROM outbox_event").update();
        WebhookBacklogMonitor.BacklogStatus recovered = monitor.checkOnce();
        assertFalse(recovered.alerting());
        assertEquals(0.0, alertingGauge());
    }

    @Test
    @DisplayName("阈值 <= 0 时关闭对应告警条件")
    void zeroThresholdDisablesAlerting() {
        properties.setAlertPendingSeconds(0);
        properties.setAlertDeadThreshold(0);
        insert("EV-ALERT-DEAD-OFF", "DEAD", Instant.now().minusSeconds(5));
        insert("EV-ALERT-PENDING-OFF", "PENDING", Instant.now().minusSeconds(3600));

        assertFalse(monitor.checkOnce().alerting());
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

    private double alertingGauge() {
        return registry.get("yichen.webhook.backlog.alerting").gauge().value();
    }

    private double alertCount() {
        return registry.find("yichen.webhook.backlog.alerts").counter().count();
    }
}
