package io.github.rock.yichen.pay.app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.rock.yichen.pay.app.PaymentApplicationService.CreatePaymentCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.IssueInvoiceCommand;
import io.github.rock.yichen.pay.app.gateway.FakePaymentGateway;
import io.github.rock.yichen.pay.core.money.Money;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Currency;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 普通支付单悬置的渠道回查收口（ADR 0112）。
 *
 * <p>与 {@code ChargeUnknownResolveJobIntegrationTest} 的分界是 {@code invoice_id}：这里只处理
 * 普通支付（账单关联为空），且永不重放——普通支付的渠道创建没有幂等键。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"yichen.webhook.enabled=false", "yichen.refund.recovery-initial-delay-ms=3600000"})
class PaymentRecoverJobIntegrationTest extends AbstractPostgresIntegrationTest {

    /**
     * 时间基准取数据库时钟：{@code updated_at} 由数据库写入，Docker 虚拟机与 JVM 时钟可能漂移几分钟，
     * 用 JVM 时间推算「安静期」边界会让候选查询落空。
     */
    private static Instant BASE;

    /** 安静期 24 小时、回查窗口 7 天，与默认配置一致。 */
    private static final String QUIET_ENOUGH = "now() - interval '25 hours'";

    private static final String TOO_FRESH = "now() - interval '1 hour'";
    private static final String BEYOND_WINDOW = "now() - interval '8 days'";

    @BeforeAll
    static void initClockFromDatabase() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement statement = connection.createStatement();
                ResultSet resultSet = statement.executeQuery("SELECT now()")) {
            resultSet.next();
            BASE = resultSet.getTimestamp(1).toInstant().truncatedTo(ChronoUnit.SECONDS);
        }
    }

    @Autowired
    private PaymentApplicationService payments;

    @Autowired
    private PaymentRecoverJob job;

    @Autowired
    private SubscriptionApplicationService subscriptions;

    @Autowired
    private FakePaymentGateway fake;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("渠道已成功但回调丢失的普通支付单被回查收口，账本与事件同步补齐")
    void recoversSubmittedPaymentByLookup() {
        String orderNo = newPayment();
        age(orderNo, QUIET_ENOUGH);
        // 只把假渠道侧改为成功，本地单保持 PAYING：模拟渠道已扣款而 webhook 丢失
        fake.verifyAndParseNotification("orderNo=" + orderNo + "&status=SUCCEEDED", Map.of());

        PaymentRecoverJob.RecoverRunSummary summary = job.runAt(BASE);

        assertEquals(1, summary.scanned(), "应只命中这一张单: " + summary);
        assertEquals(1, summary.succeeded(), "应回查确认成功: " + summary);
        assertEquals("SUCCEEDED", payments.queryPayment(orderNo).status());
        assertEquals(
                1,
                count("SELECT COUNT(*) FROM journal_entry WHERE entry_no = :no", "no", "JE-PAY-" + orderNo),
                "回查收口必须补记账本凭证");
        assertEquals(
                2,
                count("SELECT COUNT(*) FROM journal_line WHERE entry_no = :no", "no", "JE-PAY-" + orderNo),
                "结算借贷必须平衡");
        assertEquals(
                1,
                count(
                        "SELECT COUNT(*) FROM outbox_event WHERE event_type = 'payment.succeeded' AND aggregate_id = :id",
                        "id",
                        orderNo),
                "成功事件必须进 Outbox");
        assertEquals(0, summary.parked(), "收口后不应再有悬置单: " + summary);
    }

    @Test
    @DisplayName("刚创建不满安静期的普通支付单不参与回查")
    void skipsFreshPayment() {
        String orderNo = newPayment();
        age(orderNo, TOO_FRESH);

        PaymentRecoverJob.RecoverRunSummary summary = job.runAt(BASE);

        assertEquals(0, summary.scanned(), "未安静够 24 小时不应入选: " + summary);
        assertEquals("PAYING", payments.queryPayment(orderNo).status());
    }

    @Test
    @DisplayName("渠道侧查不到记录的悬置单保持支付中，且不改写更新时间")
    void keepsUnknownWhenChannelHasNoRecord() {
        String orderNo = insertParkedPayment(QUIET_ENOUGH);
        Instant before = updatedAt(orderNo);

        PaymentRecoverJob.RecoverRunSummary summary = job.runAt(BASE);

        assertEquals(1, summary.scanned(), "应命中这张历史单: " + summary);
        assertEquals(1, summary.stillUnknown(), "渠道无记录应保持未知: " + summary);
        assertEquals("PAYING", payments.queryPayment(orderNo).status());
        assertEquals(before, updatedAt(orderNo), "回查不应 touch 更新时间，否则它会永远留在候选里");
    }

    @Test
    @DisplayName("关联账单的扣款单不进本任务，避免与扣款收口抢单")
    void ignoresInvoiceBoundPayments() {
        String subscriptionId = subscriptions.createSubscription(new CreateSubscriptionCommand(
                "C-" + UUID.randomUUID(),
                "PRO",
                19900,
                "CNY",
                BASE.minus(10, ChronoUnit.DAYS),
                BASE.plus(20, ChronoUnit.DAYS),
                BASE.plus(5, ChronoUnit.DAYS)));
        String invoiceId =
                subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(BASE.minus(2, ChronoUnit.DAYS)));
        String orderNo = "PO-BILLED-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,"
                        + " amount_minor, currency, status, provider, channel_trade_no,"
                        + " refunded_minor, failure_reason, created_at, updated_at, invoice_id)"
                        + " VALUES (:id, 'MRC-DEFAULT', :orderNo, :idem, 19900, 'CNY', 'PAYING', 'fake', NULL,"
                        + " 0, NULL, now(), " + QUIET_ENOUGH + ", :invoiceId)")
                .param("id", orderNo)
                .param("orderNo", orderNo)
                .param("idem", "PAY-" + invoiceId + "-A1")
                .param("invoiceId", invoiceId)
                .update();

        PaymentRecoverJob.RecoverRunSummary summary = job.runAt(BASE);

        assertEquals(0, summary.scanned(), "账单关联单归扣款收口，不应出现在这里: " + summary);
        assertEquals("PAYING", payments.queryPayment(orderNo).status());
    }

    @Test
    @DisplayName("超出回查窗口的悬置单只计悬置，不再自动查询")
    void parksBeyondWindow() {
        String orderNo = insertParkedPayment(BEYOND_WINDOW);

        PaymentRecoverJob.RecoverRunSummary summary = job.runAt(BASE);

        assertEquals(0, summary.scanned(), "超窗口单不应再被自动回查: " + summary);
        assertEquals(1, summary.parked(), "超窗口单必须计入悬置: " + summary);
        assertEquals("PAYING", payments.queryPayment(orderNo).status());
    }

    /** 走真实创建链路建一张普通支付单：假渠道受理后本地落在 {@code PAYING}。 */
    private String newPayment() {
        String orderNo = payments.createPayment(
                new CreatePaymentCommand(
                        null,
                        "MO-" + UUID.randomUUID(),
                        Money.ofMinor(19900, Currency.getInstance("CNY")),
                        "回查收口测试",
                        "IDEM-" + UUID.randomUUID()),
                null);
        assertEquals("PAYING", payments.queryPayment(orderNo).status(), "假渠道受理后应落在 PAYING");
        return orderNo;
    }

    /** 直接落一张历史普通支付单，用于构造渠道侧根本没有记录的悬置场景。 */
    private String insertParkedPayment(String updatedAtSql) {
        String orderNo = "PO-LEGACY-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,"
                        + " amount_minor, currency, status, provider, channel_trade_no,"
                        + " refunded_minor, failure_reason, created_at, updated_at, invoice_id)"
                        + " VALUES (:id, 'MRC-DEFAULT', :orderNo, :idem, 19900, 'CNY', 'PAYING', 'fake', NULL,"
                        + " 0, NULL, now(), " + updatedAtSql + ", NULL)")
                .param("id", orderNo)
                .param("orderNo", orderNo)
                .param("idem", "IDEM-" + UUID.randomUUID())
                .update();
        return orderNo;
    }

    private void age(String orderNo, String updatedAtSql) {
        jdbc.sql("UPDATE payment_order SET updated_at = " + updatedAtSql + " WHERE id = :id")
                .param("id", orderNo)
                .update();
    }

    private Instant updatedAt(String orderNo) {
        return jdbc.sql("SELECT updated_at FROM payment_order WHERE id = :id")
                .param("id", orderNo)
                .query(java.sql.Timestamp.class)
                .single()
                .toInstant();
    }

    private long count(String sql, String param, String value) {
        return jdbc.sql(sql).param(param, value).query(Long.class).single();
    }
}
