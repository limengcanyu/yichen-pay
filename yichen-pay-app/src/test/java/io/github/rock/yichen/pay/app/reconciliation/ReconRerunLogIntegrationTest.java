package io.github.rock.yichen.pay.app.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.app.gateway.FakeChannelStatementProvider;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.core.port.ChannelStatementPort;
import io.github.rock.yichen.pay.core.port.ChannelStatementPort.ChannelStatementRecord;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

/**
 * 重跑历史（ADR 0080）：每次重跑写一条只增不改的留痕，按业务日倒序可查，计数必须与当时对比一致。
 */
@SpringBootTest
@Testcontainers
class ReconRerunLogIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private PaymentApplicationService payments;

    @Autowired
    private ReconciliationService reconciliation;

    @Autowired
    private FakeChannelStatementProvider statements;

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void clean() {
        jdbc.sql(
                        """
                        TRUNCATE TABLE recon_rerun_log, recon_diff_ticket, recon_item, recon_batch,
                                       channel_statement, journal_line, journal_entry, refund_order, payment_order
                        RESTART IDENTITY CASCADE
                        """)
                .update();
        statements.clear();
    }

    @Test
    @DisplayName("重跑写一条留痕，计数与当时对比一致，操作人取传入值")
    void writesLogWithComparisonCounts() {
        String closedNo = createPaidWithoutStatement();
        String unchangedNo = createPaidWithoutStatement();
        ReconciliationService.BatchSummary first = reconciliation.reconcile(bizDate());
        assertEquals(2, first.diffCount());

        statements.record(statement("fake-" + closedNo, 10_000, "SUCCEEDED"));
        statements.record(statement("fake-external-1", 8_800, "SUCCEEDED"));

        ReconciliationService.RerunResult rerun = reconciliation.rerunBatch(first.id(), "ops-zhang");
        ReconciliationService.RerunComparison comparison = rerun.comparison();

        List<ReconciliationService.RerunLog> logs = reconciliation.rerunLogs(bizDate(), 20);
        assertEquals(1, logs.size());
        ReconciliationService.RerunLog log = logs.get(0);
        assertEquals(first.id(), log.previousBatchId());
        assertEquals(rerun.batch().id(), log.newBatchId());
        assertEquals(bizDate(), log.bizDate());
        assertEquals("fake", log.provider());
        assertEquals(comparison.previousDiffCount(), log.previousDiffCount());
        assertEquals(comparison.diffCount(), log.diffCount());
        assertEquals(comparison.closed().size(), log.closedCount());
        assertEquals(comparison.opened().size(), log.openedCount());
        assertEquals(comparison.changed().size(), log.changedCount());
        assertEquals(comparison.unchangedCount(), log.unchangedCount());
        assertFalse(log.truncated());
        assertEquals("ops-zhang", log.operator());
        assertEquals(1, log.closedCount());
        assertEquals(1, log.openedCount());
        assertEquals(1, log.unchangedCount());
        assertEquals(2, log.previousDiffCount());
        assertEquals(2, log.diffCount());
    }

    @Test
    @DisplayName("同一天重跑两次留两条，倒序返回，旧批次号指向已被删除的批次也不影响")
    void keepsOneLogPerRerunInReverseOrder() {
        String orderNo = createPaidWithoutStatement();
        ReconciliationService.BatchSummary first = reconciliation.reconcile(bizDate());
        statements.record(statement("fake-" + orderNo, 10_000, "SUCCEEDED"));

        ReconciliationService.RerunResult second = reconciliation.rerunBatch(first.id(), "ops-a");
        ReconciliationService.RerunResult third =
                reconciliation.rerunBatch(second.batch().id(), "ops-b");

        List<ReconciliationService.RerunLog> logs = reconciliation.rerunLogs(bizDate(), 20);
        assertEquals(2, logs.size());
        assertEquals(third.batch().id(), logs.get(0).newBatchId());
        assertEquals("ops-b", logs.get(0).operator());
        assertEquals(second.batch().id(), logs.get(0).previousBatchId());
        assertEquals(0, logs.get(0).diffCount());
        assertEquals(first.id(), logs.get(1).previousBatchId());
        assertEquals(second.batch().id(), logs.get(1).newBatchId());
        assertEquals("ops-a", logs.get(1).operator());
        // 旧批次确实已经不在表里，留痕照样查得到（无外键，ADR 0080 决策 2）
        assertEquals(
                0,
                jdbc.sql("SELECT COUNT(*) FROM recon_batch WHERE id = :id")
                        .param("id", first.id())
                        .query(Integer.class)
                        .single());
    }

    @Test
    @DisplayName("开放 API 触发的重跑记为 api，其它业务日查不到")
    void openApiRerunRecordsApiOperator() {
        createPaidWithoutStatement();
        ReconciliationService.BatchSummary first = reconciliation.reconcile(bizDate());

        reconciliation.rerunBatch(first.id());

        List<ReconciliationService.RerunLog> logs = reconciliation.rerunLogs(bizDate(), 20);
        assertEquals(1, logs.size());
        assertEquals("api", logs.get(0).operator());
        assertTrue(reconciliation.rerunLogs(bizDate().minusDays(1), 20).isEmpty());
    }

    @Test
    @DisplayName("limit 被夹到 1..200，业务日为空直接拒绝")
    void clampsLimitAndRejectsNullBizDate() {
        String orderNo = createPaidWithoutStatement();
        ReconciliationService.BatchSummary batch = reconciliation.reconcile(bizDate());
        statements.record(statement("fake-" + orderNo, 10_000, "SUCCEEDED"));
        reconciliation.rerunBatch(batch.id(), "ops-a");
        reconciliation.rerunBatch(reconciliation.reconcile(bizDate()).id(), "ops-b");

        assertEquals(1, reconciliation.rerunLogs(bizDate(), 0).size());
        assertEquals(2, reconciliation.rerunLogs(bizDate(), 10_000).size());
        assertThrows(NullPointerException.class, () -> reconciliation.rerunLogs(null, 20));
    }

    private String createPaidWithoutStatement() {
        String id = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null, unique("M"), Money.ofMinor(10_000, CNY), "重跑留痕测试", unique("IDEM")));
        payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        statements.clear();
        return id;
    }

    private ChannelStatementRecord statement(String bizNo, long amountMinor, String status) {
        return new ChannelStatementRecord(
                ChannelStatementPort.Kind.PAYMENT, bizNo, amountMinor, "CNY", status, Instant.now());
    }

    private LocalDate bizDate() {
        return LocalDate.now(ZONE);
    }

    private String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }
}
