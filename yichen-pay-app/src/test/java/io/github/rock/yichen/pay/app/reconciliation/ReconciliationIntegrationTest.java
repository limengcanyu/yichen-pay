package io.github.rock.yichen.pay.app.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import java.util.Map;
import java.util.NoSuchElementException;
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

@SpringBootTest
@Testcontainers
class ReconciliationIntegrationTest {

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
    @DisplayName("当日支付与退款与渠道流水一致时全部匹配，不生成差错工单")
    void matchesLocalPaymentAndRefund() {
        String paymentId = createPaid(10_000);
        payments.refund(new PaymentApplicationService.RefundCommand(
                null, paymentId, Money.ofMinor(4_000, CNY), unique("RIDEM"), "部分退款"));

        ReconciliationService.BatchSummary batch = reconciliation.reconcile(bizDate());

        assertEquals(2, batch.totalCount());
        assertEquals(2, batch.matchedCount());
        assertEquals(0, batch.diffCount());
        ReconciliationService.BatchDetail detail = reconciliation.queryBatch(batch.id());
        assertEquals(2, detail.items().size());
        assertTrue(detail.items().stream().allMatch(item -> "MRC-DEFAULT".equals(item.merchantId())));
        assertTrue(detail.tickets().isEmpty());
    }

    @Test
    @DisplayName("对账明细归属商户，按商户查询只返回本商户切片")
    void reconciliationIsScopedByMerchant() {
        String merchantA = unique("MRC");
        String merchantB = unique("MRC");
        insertMerchant(merchantA);
        insertMerchant(merchantB);
        String paymentA = createPaidFor(merchantA, 10_000);
        String paymentB = createPaidFor(merchantB, 20_000);

        statements.clear();
        statements.record(statement(ChannelStatementPort.Kind.PAYMENT, "fake-" + paymentA, 10_000, "SUCCEEDED"));
        statements.record(statement(ChannelStatementPort.Kind.PAYMENT, "fake-" + paymentB, 20_000, "SUCCEEDED"));

        ReconciliationService.BatchSummary batch = reconciliation.reconcile(bizDate());
        assertEquals(2, reconciliation.queryBatch(batch.id()).items().size());

        ReconciliationService.BatchDetail scoped = reconciliation.queryBatch(batch.id(), merchantA);
        assertEquals(1, scoped.items().size());
        assertEquals("fake-" + paymentA, scoped.items().get(0).bizNo());
        assertEquals(merchantA, scoped.items().get(0).merchantId());
        // 商户视角的批次汇总按本商户明细重算
        assertEquals(1, scoped.batch().totalCount());
        assertEquals(1, scoped.batch().matchedCount());
        assertEquals(0, scoped.batch().diffCount());

        assertThrows(NoSuchElementException.class, () -> reconciliation.queryBatch(batch.id(), "MRC-NOT-EXISTS"));
    }

    @Test
    @DisplayName("本地与渠道金额不一致时标记 AMOUNT_MISMATCH 并生成工单")
    void reportsAmountMismatch() {
        String paymentId = createPaid(10_000);
        String tradeNo = "fake-" + paymentId;
        statements.clear();
        statements.record(statement(ChannelStatementPort.Kind.PAYMENT, tradeNo, 9_000, "SUCCEEDED"));

        ReconciliationService.BatchDetail detail =
                reconciliation.queryBatch(reconciliation.reconcile(bizDate()).id());

        assertEquals(1, detail.items().size());
        assertEquals("AMOUNT_MISMATCH", detail.items().get(0).diffType());
        assertEquals(9_000L, detail.items().get(0).channelAmountMinor());
        assertEquals(1, detail.tickets().size());
        assertEquals("AMOUNT_MISMATCH", detail.tickets().get(0).diffType());
        assertEquals("OPEN", detail.tickets().get(0).status());
    }

    @Test
    @DisplayName("本地成功但渠道流水非成功时标记 STATUS_MISMATCH")
    void reportsStatusMismatch() {
        String paymentId = createPaid(10_000);
        String tradeNo = "fake-" + paymentId;
        statements.clear();
        statements.record(statement(ChannelStatementPort.Kind.PAYMENT, tradeNo, 10_000, "FAILED"));

        ReconciliationService.BatchDetail detail =
                reconciliation.queryBatch(reconciliation.reconcile(bizDate()).id());

        assertEquals(1, detail.items().size());
        assertEquals("STATUS_MISMATCH", detail.items().get(0).diffType());
        assertEquals(1, detail.tickets().size());
    }

    @Test
    @DisplayName("本地有单、渠道无流水时标记 LOCAL_ONLY")
    void reportsLocalOnly() {
        createPaid(10_000);
        statements.clear();

        ReconciliationService.BatchDetail detail =
                reconciliation.queryBatch(reconciliation.reconcile(bizDate()).id());

        assertEquals(1, detail.items().size());
        assertEquals("LOCAL_ONLY", detail.items().get(0).diffType());
        assertEquals(1, detail.tickets().size());
    }

    @Test
    @DisplayName("渠道有流水、本地无单时标记 CHANNEL_ONLY")
    void reportsChannelOnly() {
        statements.record(statement(ChannelStatementPort.Kind.PAYMENT, "fake-ext-1", 8_800, "SUCCEEDED"));

        ReconciliationService.BatchSummary batch = reconciliation.reconcile(bizDate());

        assertEquals(1, batch.totalCount());
        assertEquals(0, batch.matchedCount());
        assertEquals(1, batch.diffCount());
        ReconciliationService.BatchDetail detail = reconciliation.queryBatch(batch.id());
        assertEquals("CHANNEL_ONLY", detail.items().get(0).diffType());
        assertEquals(1, detail.tickets().size());
    }

    @Test
    @DisplayName("同一业务日重复触发返回同一批次，不重复落库")
    void reconcileIsIdempotentPerBusinessDay() {
        createPaid(10_000);

        ReconciliationService.BatchSummary first = reconciliation.reconcile(bizDate());
        statements.record(statement(ChannelStatementPort.Kind.PAYMENT, "fake-ext-2", 5_000, "SUCCEEDED"));
        ReconciliationService.BatchSummary second = reconciliation.reconcile(bizDate());

        assertEquals(first.id(), second.id());
        assertEquals(first.totalCount(), second.totalCount());
        assertEquals(0, second.diffCount());
        Integer batches = jdbc.sql("SELECT COUNT(*) FROM recon_batch")
                .query(Integer.class)
                .single();
        assertEquals(1, batches);
    }

    @Test
    @DisplayName("差错工单可标记为已处理，重复处理保持幂等")
    void resolvesTicketIdempotently() {
        statements.record(statement(ChannelStatementPort.Kind.REFUND, "fake-ext-3", 2_000, "SUCCEEDED"));
        ReconciliationService.BatchSummary batch = reconciliation.reconcile(bizDate());
        ReconciliationService.ReconTicket ticket =
                reconciliation.queryBatch(batch.id()).tickets().get(0);

        ReconciliationService.ReconTicket resolved = reconciliation.resolveTicket(ticket.id(), "已核对渠道账单");
        assertEquals("RESOLVED", resolved.status());
        assertEquals("已核对渠道账单", resolved.remark());
        assertNotNull(resolved.updatedAt());

        ReconciliationService.ReconTicket again = reconciliation.resolveTicket(ticket.id(), "重复处理");
        assertEquals("RESOLVED", again.status());
        assertEquals("已核对渠道账单", again.remark());
    }

    @Test
    @DisplayName("补录缺失渠道流水后重跑批次，差异闭合且工单清零")
    void rerunBatchClosesDiffAfterImportingStatement() {
        String paymentId = createPaid(10_000);
        statements.clear();

        ReconciliationService.BatchSummary first = reconciliation.reconcile(bizDate());
        ReconciliationService.BatchDetail firstDetail = reconciliation.queryBatch(first.id());
        assertEquals(1, firstDetail.tickets().size());
        assertEquals("LOCAL_ONLY", firstDetail.items().get(0).diffType());

        statements.record(statement(ChannelStatementPort.Kind.PAYMENT, "fake-" + paymentId, 10_000, "SUCCEEDED"));

        ReconciliationService.RerunResult rerun = reconciliation.rerunBatch(first.id());
        ReconciliationService.BatchDetail rerunDetail =
                reconciliation.queryBatch(rerun.batch().id());

        // 旧批次被删除后复算，生成新批次；差异闭合
        assertThrows(NoSuchElementException.class, () -> reconciliation.queryBatch(first.id()));
        assertEquals(1, rerun.batch().totalCount());
        assertEquals(1, rerun.batch().matchedCount());
        assertEquals(0, rerun.batch().diffCount());
        assertTrue(rerunDetail.tickets().isEmpty());
        assertEquals("MATCHED", rerunDetail.items().get(0).diffType());
        // 重跑对比（ADR 0079）：1 张差异已闭合，无新开、无类型变化
        assertEquals(1, rerun.comparison().previousDiffCount());
        assertEquals(0, rerun.comparison().diffCount());
        assertEquals(1, rerun.comparison().closed().size());
        assertEquals("LOCAL_ONLY", rerun.comparison().closed().get(0).fromDiffType());
        assertEquals("MATCHED", rerun.comparison().closed().get(0).toDiffType());
        assertTrue(rerun.comparison().opened().isEmpty());
        assertTrue(rerun.comparison().changed().isEmpty());
    }

    @Test
    @DisplayName("重跑不存在的批次抛 NoSuchElementException")
    void rerunUnknownBatchThrows() {
        assertThrows(NoSuchElementException.class, () -> reconciliation.rerunBatch("RB-not-exists"));
    }

    private String createPaid(long amountMinor) {
        return createPaidFor(null, amountMinor);
    }

    private String createPaidFor(String merchantId, long amountMinor) {
        String id = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                merchantId, unique("M"), Money.ofMinor(amountMinor, CNY), "对账测试", unique("IDEM")));
        payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        return id;
    }

    private void insertMerchant(String id) {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO NOTHING
                        """)
                .param("id", id)
                .param("code", id.toLowerCase())
                .param("name", "对账商户 " + id)
                .update();
    }

    private ChannelStatementRecord statement(
            ChannelStatementPort.Kind kind, String bizNo, long amountMinor, String status) {
        return new ChannelStatementRecord(kind, bizNo, amountMinor, "CNY", status, Instant.now());
    }

    private LocalDate bizDate() {
        return LocalDate.now(ZONE);
    }

    private String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }
}
