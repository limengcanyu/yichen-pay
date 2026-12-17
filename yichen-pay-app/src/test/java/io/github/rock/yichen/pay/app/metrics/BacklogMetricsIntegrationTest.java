package io.github.rock.yichen.pay.app.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 积压指标直接读数据库，用真实 PostgreSQL 验证 Gauge 取值；不启动 Web 容器。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"yichen.webhook.enabled=false", "yichen.refund.recovery-initial-delay-ms=3600000"})
@AutoConfigureMetrics
@Testcontainers
class BacklogMetricsIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private MeterRegistry registry;

    @Test
    @DisplayName("退款卡单数量与最老等待时间反映 PROCESSING 记录")
    void refundProcessingGaugesTrackStuckRefunds() {
        String paymentId = insertPayment(Instant.now().minus(1, ChronoUnit.DAYS));
        insertRefund(paymentId, "PROCESSING", Instant.now().minus(120, ChronoUnit.SECONDS));
        insertRefund(paymentId, "SUCCEEDED", Instant.now().minus(1, ChronoUnit.HOURS));

        assertEquals(1.0, gauge("yichen.refund.processing"));
        assertEquals(120.0, gauge("yichen.refund.processing.oldest.seconds"), 60.0, "最老等待时间应接近插入的 120 秒，容差覆盖测试执行耗时");
    }

    @Test
    @DisplayName("对账工单按状态计数，最老 OPEN 工单时间正确")
    void reconciliationTicketGaugesTrackOpenTickets() {
        String batchId = insertBatch();
        long itemId = insertReconItem(batchId);
        insertTicket(batchId, itemId, "OPEN", Instant.now().minus(2, ChronoUnit.HOURS));
        insertTicket(batchId, itemId, "RESOLVED", Instant.now().minus(3, ChronoUnit.HOURS));

        assertEquals(
                1.0,
                registry.get("yichen.reconciliation.tickets")
                        .tag("status", "OPEN")
                        .gauge()
                        .value());
        assertEquals(
                1.0,
                registry.get("yichen.reconciliation.tickets")
                        .tag("status", "RESOLVED")
                        .gauge()
                        .value());
        assertEquals(
                7200.0, gauge("yichen.reconciliation.tickets.oldest.open.seconds"), 300.0, "最老 OPEN 工单应接近插入的 2 小时");
        assertTrue(gauge("yichen.reconciliation.tickets.oldest.open.seconds") < 7500.0);
    }

    private double gauge(String name) {
        return registry.get(name).gauge().value();
    }

    private String insertPayment(Instant createdAt) {
        String id = "PAY-" + UUID.randomUUID();
        jdbc.sql(
                        """
                        INSERT INTO payment_order (
                            id, merchant_order_no, idempotency_key, amount_minor, currency, status,
                            merchant_id, created_at, updated_at)
                        VALUES (
                            :id, :orderNo, :idem, 1000, 'CNY', 'SUCCEEDED',
                            'MRC-DEFAULT', :createdAt, :createdAt)
                        """)
                .param("id", id)
                .param("orderNo", "M-" + UUID.randomUUID())
                .param("idem", "IDEM-" + UUID.randomUUID())
                .param("createdAt", Timestamp.from(createdAt))
                .update();
        return id;
    }

    private void insertRefund(String paymentId, String status, Instant createdAt) {
        jdbc.sql(
                        """
                        INSERT INTO refund_order (
                            id, payment_order_id, idempotency_key, amount_minor, currency,
                            status, created_at, updated_at)
                        VALUES (
                            :id, :paymentId, :idem, 500, 'CNY',
                            :status, :createdAt, :createdAt)
                        """)
                .param("id", "REF-" + UUID.randomUUID())
                .param("paymentId", paymentId)
                .param("idem", "RIDEM-" + UUID.randomUUID())
                .param("status", status)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }

    private String insertBatch() {
        String id = "BATCH-" + UUID.randomUUID();
        jdbc.sql(
                        """
                        INSERT INTO recon_batch (
                            id, biz_date, provider, status, total_count, matched_count, diff_count, created_at)
                        VALUES (
                            :id, CURRENT_DATE - 1, :provider, 'COMPLETED', 1, 0, 1, :createdAt)
                        """)
                .param("id", id)
                .param("provider", "t" + UUID.randomUUID().toString().substring(0, 8))
                .param("createdAt", Timestamp.from(Instant.now().minus(3, ChronoUnit.HOURS)))
                .update();
        return id;
    }

    private long insertReconItem(String batchId) {
        Long id = jdbc.sql(
                        """
                        INSERT INTO recon_item (
                            batch_id, kind, biz_no, local_amount_minor, diff_type, created_at)
                        VALUES (
                            :batchId, 'PAYMENT', :bizNo, 1000, 'LOCAL_ONLY', :createdAt)
                        RETURNING id
                        """)
                .param("batchId", batchId)
                .param("bizNo", "BIZ-" + UUID.randomUUID())
                .param("createdAt", Timestamp.from(Instant.now().minus(3, ChronoUnit.HOURS)))
                .query(Long.class)
                .single();
        return id == null ? 0L : id;
    }

    private void insertTicket(String batchId, long itemId, String status, Instant createdAt) {
        jdbc.sql(
                        """
                        INSERT INTO recon_diff_ticket (
                            id, batch_id, recon_item_id, diff_type, status, created_at, updated_at)
                        VALUES (
                            :id, :batchId, :itemId, 'LOCAL_ONLY', :status, :createdAt, :createdAt)
                        """)
                .param("id", "TICKET-" + UUID.randomUUID())
                .param("batchId", batchId)
                .param("itemId", itemId)
                .param("status", status)
                .param("createdAt", Timestamp.from(createdAt))
                .update();
    }
}
