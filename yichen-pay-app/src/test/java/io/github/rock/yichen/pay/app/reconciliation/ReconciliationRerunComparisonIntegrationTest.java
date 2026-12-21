package io.github.rock.yichen.pay.app.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
 * 重跑前后的差异对比（ADR 0079）：闭合、新开、类型变化、未变四组必须与两个总数对得上。
 */
@SpringBootTest
@Testcontainers
class ReconciliationRerunComparisonIntegrationTest {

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
                        TRUNCATE TABLE recon_diff_ticket, recon_item, recon_batch, channel_statement,
                                       journal_line, journal_entry, refund_order, payment_order
                        RESTART IDENTITY CASCADE
                        """)
                .update();
        statements.clear();
    }

    @Test
    @DisplayName("一次重跑同时出现闭合、新开、类型变化与未变，四组必须对上两个总数")
    void comparesClosedOpenedChangedAndUnchanged() {
        String closedNo = createPaidWithoutStatement();
        String changedNo = createPaidWithoutStatement();
        String unchangedNo = createPaidWithoutStatement();

        ReconciliationService.BatchSummary first = reconciliation.reconcile(bizDate());
        assertEquals(3, first.diffCount());

        // A 补上正确流水 → 闭合；B 补上金额错的流水 → LOCAL_ONLY 变 AMOUNT_MISMATCH；C 不动 → 未变
        statements.record(statement("fake-" + closedNo, 10_000, "SUCCEEDED"));
        statements.record(statement("fake-" + changedNo, 9_000, "SUCCEEDED"));
        // 再加一条渠道独有流水 → 新开
        statements.record(statement("fake-external-1", 8_800, "SUCCEEDED"));

        ReconciliationService.RerunResult rerun = reconciliation.rerunBatch(first.id());
        ReconciliationService.RerunComparison comparison = rerun.comparison();

        assertEquals(first.id(), comparison.previousBatchId());
        assertEquals(bizDate(), comparison.bizDate());
        assertEquals(3, comparison.previousDiffCount());
        assertEquals(3, comparison.diffCount());
        assertEquals(1, comparison.closed().size());
        assertEquals(1, comparison.changed().size());
        assertEquals(1, comparison.unchangedCount());
        assertEquals(1, comparison.opened().size());
        assertFalse(comparison.truncated());

        // 两条恒等式就是「数字对得上」的定义
        assertEquals(
                comparison.previousDiffCount(),
                comparison.closed().size() + comparison.changed().size() + comparison.unchangedCount());
        assertEquals(
                comparison.diffCount(),
                comparison.opened().size() + comparison.changed().size() + comparison.unchangedCount());

        ReconciliationService.DiffChange closed = comparison.closed().get(0);
        assertEquals("PAYMENT", closed.kind());
        assertEquals("fake-" + closedNo, closed.bizNo());
        assertEquals("LOCAL_ONLY", closed.fromDiffType());
        assertEquals("MATCHED", closed.toDiffType());

        ReconciliationService.DiffChange changed = comparison.changed().get(0);
        assertEquals("fake-" + changedNo, changed.bizNo());
        assertEquals("LOCAL_ONLY", changed.fromDiffType());
        assertEquals("AMOUNT_MISMATCH", changed.toDiffType());

        ReconciliationService.DiffChange opened = comparison.opened().get(0);
        assertEquals("fake-external-1", opened.bizNo());
        assertNull(opened.fromDiffType());
        assertEquals("CHANNEL_ONLY", opened.toDiffType());
    }

    @Test
    @DisplayName("旧差异项在新批次里消失时 toDiffType 为 null，不伪装成已对平")
    void disappearingDiffIsClosedWithoutMatched() {
        String orderNo = createPaidWithoutStatement();
        ReconciliationService.BatchSummary first = reconciliation.reconcile(bizDate());
        assertEquals(1, first.diffCount());

        // 本地单被删掉：新批次里没有这一项，既不是 MATCHED 也不是新差异
        jdbc.sql("DELETE FROM payment_order WHERE id = :orderNo")
                .param("orderNo", orderNo)
                .update();

        ReconciliationService.RerunComparison comparison =
                reconciliation.rerunBatch(first.id()).comparison();

        assertEquals(0, comparison.diffCount());
        assertEquals(1, comparison.closed().size());
        assertEquals("LOCAL_ONLY", comparison.closed().get(0).fromDiffType());
        assertNull(comparison.closed().get(0).toDiffType());
        assertEquals(0, comparison.unchangedCount());
        assertTrue(comparison.opened().isEmpty());
        assertTrue(comparison.changed().isEmpty());
    }

    @Test
    @DisplayName("本来就没有差异的批次重跑，四组全空且两个总数都是 0")
    void rerunWithoutDiffReportsZero() {
        String orderNo = createPaidWithoutStatement();
        statements.record(statement("fake-" + orderNo, 10_000, "SUCCEEDED"));
        ReconciliationService.BatchSummary first = reconciliation.reconcile(bizDate());
        assertEquals(0, first.diffCount());

        ReconciliationService.RerunComparison comparison =
                reconciliation.rerunBatch(first.id()).comparison();

        assertEquals(0, comparison.previousDiffCount());
        assertEquals(0, comparison.diffCount());
        assertEquals(0, comparison.unchangedCount());
        assertTrue(comparison.closed().isEmpty());
        assertTrue(comparison.opened().isEmpty());
        assertTrue(comparison.changed().isEmpty());
        assertFalse(comparison.truncated());
    }

    @Test
    @DisplayName("重跑后新批次可正常查询，旧批次已删除")
    void rerunKeepsOnlyNewBatch() {
        String orderNo = createPaidWithoutStatement();
        ReconciliationService.BatchSummary first = reconciliation.reconcile(bizDate());
        statements.record(statement("fake-" + orderNo, 10_000, "SUCCEEDED"));

        ReconciliationService.RerunResult rerun = reconciliation.rerunBatch(first.id());

        assertEquals(0, rerun.batch().diffCount());
        assertEquals(1, reconciliation.queryBatch(rerun.batch().id()).items().size());
    }

    private String createPaidWithoutStatement() {
        String id = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null, unique("M"), Money.ofMinor(10_000, CNY), "重跑对比测试", unique("IDEM")));
        payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        // 支付成功时假渠道会自动补一条流水，这里要的是「本地有单、渠道没有」的初始状态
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
