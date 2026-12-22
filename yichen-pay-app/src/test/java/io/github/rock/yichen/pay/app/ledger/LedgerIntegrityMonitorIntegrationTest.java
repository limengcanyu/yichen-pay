package io.github.rock.yichen.pay.app.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.core.money.Money;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Currency;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 账本一致性巡检定时化（ADR 0088）：指标随巡检更新、只在状态切换时累加告警、异常不外溢。
 *
 * <p>与 {@code LedgerIntegrityIntegrationTest} 一样，每轮先把残留的成功单据置终态，
 * 保证 {@code scanned} 与 {@code findings} 可重复断言。
 */
@SpringBootTest(
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.ledger.integrity.enabled=false"
        })
@Execution(ExecutionMode.SAME_THREAD)
class LedgerIntegrityMonitorIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Currency CNY = Currency.getInstance("CNY");

    @Autowired
    private LedgerIntegrityMonitor monitor;

    @Autowired
    private LedgerIntegrityProperties properties;

    @Autowired
    private PaymentApplicationService payments;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private MeterRegistry registry;

    @BeforeEach
    void reset() {
        // 基类每个方法前已全量 truncate；这里只复位本配置与上一轮遗留的告警状态
        properties.setScanLimit(200);
        properties.setAlertThreshold(1);
        monitor.checkOnce();
    }

    @Test
    @DisplayName("凭证齐全时差异为 0，扫描数非 0，指标复位")
    void healthyLedgerReportsZeroFindings() {
        paidPayment(10_000);

        LedgerIntegrityMonitor.IntegrityStatus status = monitor.checkOnce();

        assertFalse(status.alerting());
        assertEquals(1, status.scanned());
        assertEquals(0, status.findings());
        assertEquals(1.0, gauge("yichen.ledger.integrity.scanned"));
        assertEquals(0.0, gauge("yichen.ledger.integrity.findings"));
        assertEquals(0.0, gauge("yichen.ledger.integrity.alerting"));
    }

    @Test
    @DisplayName("缺凭证时进入告警，持续期间不重复累加，补回后复位")
    void alertsOnTransitionOnly() {
        String paymentId = paidPayment(10_000);
        deleteEntry("JE-PAY-" + paymentId);
        double alertsBefore = counter("yichen.ledger.integrity.alerts");
        // detected 是累计值、跨用例共享同一 registry，只能断言增量
        double detectedBefore = counter("yichen.ledger.integrity.findings.detected", "issue", "MISSING_ENTRY");

        LedgerIntegrityMonitor.IntegrityStatus first = monitor.checkOnce();
        assertTrue(first.alerting());
        assertEquals(1, first.findings());
        assertEquals(1.0, gauge("yichen.ledger.integrity.alerting"));
        assertEquals(alertsBefore + 1, counter("yichen.ledger.integrity.alerts"));
        assertEquals(
                detectedBefore + 1, counter("yichen.ledger.integrity.findings.detected", "issue", "MISSING_ENTRY"));

        // 持续告警：不再累加告警次数
        monitor.checkOnce();
        assertEquals(alertsBefore + 1, counter("yichen.ledger.integrity.alerts"));

        // 单据置终态让差异消失，恢复后告警指标归零
        jdbc.sql("UPDATE payment_order SET status = 'CLOSED', updated_at = now() WHERE id = :id")
                .param("id", paymentId)
                .update();
        LedgerIntegrityMonitor.IntegrityStatus recovered = monitor.checkOnce();
        assertFalse(recovered.alerting());
        assertEquals(0, recovered.findings());
        assertEquals(0.0, gauge("yichen.ledger.integrity.alerting"));
    }

    @Test
    @DisplayName("扫描上限为 0 时收进 1，不会静默变成空扫")
    void clampsScanLimitInsteadOfScanningNothing() {
        paidPayment(10_000);
        properties.setScanLimit(0);

        LedgerIntegrityMonitor.IntegrityStatus status = monitor.checkOnce();

        assertEquals(1, status.scanned(), "limit 被收进 1，仍会扫到一条");
    }

    @Test
    @DisplayName("阈值放宽到 2 时单条差异不告警")
    void alertThresholdSuppressesSingleFinding() {
        String paymentId = paidPayment(10_000);
        deleteEntry("JE-PAY-" + paymentId);
        properties.setAlertThreshold(2);

        LedgerIntegrityMonitor.IntegrityStatus status = monitor.checkOnce();

        assertFalse(status.alerting());
        assertEquals(1, status.findings());
        assertEquals(0.0, gauge("yichen.ledger.integrity.alerting"));
    }

    @Test
    @DisplayName("开关关闭时调度入口不执行巡检")
    void disabledSchedulerSkipsScan() {
        properties.setEnabled(false);
        double runsBefore = counter("yichen.ledger.integrity.runs");

        monitor.scheduledCheck();

        assertEquals(runsBefore, counter("yichen.ledger.integrity.runs"));
    }

    private String paidPayment(long amountMinor) {
        String id = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null, unique("M"), Money.ofMinor(amountMinor, CNY), "账本巡检监控测试", unique("IDEM")));
        payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        return id;
    }

    private void deleteEntry(String entryNo) {
        jdbc.sql("DELETE FROM journal_line WHERE entry_no = :entryNo")
                .param("entryNo", entryNo)
                .update();
        jdbc.sql("DELETE FROM journal_entry WHERE entry_no = :entryNo")
                .param("entryNo", entryNo)
                .update();
    }

    private double gauge(String name) {
        return registry.get(name).gauge().value();
    }

    private double counter(String name, String... tags) {
        return registry.get(name).tags(tags).counter().count();
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }
}
