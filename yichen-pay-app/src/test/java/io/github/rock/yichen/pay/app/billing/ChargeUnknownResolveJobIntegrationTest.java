package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.InvoiceDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.IssueInvoiceCommand;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 结果未知扣款的收口（ADR 0035 / 0036）。用例之间有先后依赖：收口任务按全库扫描，
 * 后跑用例观察到的摘要会被前面的用例影响，因此固定执行顺序并只断言本用例自己的账单。
 * 窗口内走原幂等键重放，窗口外与缺支付方式走渠道只读回查，两者共用同一回写路径。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"yichen.webhook.enabled=false", "yichen.refund.recovery-initial-delay-ms=3600000"})
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ChargeUnknownResolveJobIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    /**
     * 时间基准取数据库时钟：扣款单的 {@code updated_at} 由数据库 {@code now()} 写入，
     * Docker 虚拟机时钟与宿主机 JVM 时钟可能漂移几分钟，用 JVM 时间推算窗口会让候选查询落空。
     */
    private static Instant BASE;

    private static Instant PERIOD_START;
    private static Instant PERIOD_END;
    private static Instant TRIAL_END;
    private static Instant DUE_AT;
    /** 结果未知单的「安静期」10 分钟，重放窗口 24 小时，与默认配置一致。 */
    private static Instant READY;

    private static Instant BEYOND_WINDOW;

    @BeforeAll
    static void initClockFromDatabase() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement statement = connection.createStatement();
                ResultSet resultSet = statement.executeQuery("SELECT now()")) {
            resultSet.next();
            BASE = resultSet.getTimestamp(1).toInstant().truncatedTo(ChronoUnit.SECONDS);
        }
        PERIOD_START = BASE.minus(10, ChronoUnit.DAYS);
        PERIOD_END = BASE.plus(20, ChronoUnit.DAYS);
        TRIAL_END = BASE.plus(5, ChronoUnit.DAYS);
        DUE_AT = BASE.minus(2, ChronoUnit.DAYS);
        READY = BASE.plus(11, ChronoUnit.MINUTES);
        BEYOND_WINDOW = BASE.plus(2, ChronoUnit.DAYS);
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private SubscriptionApplicationService subscriptions;

    @Autowired
    private SubscriptionChargeJob chargeJob;

    @Autowired
    private ChargeUnknownResolveJob resolveJob;

    @Autowired
    private PaymentApplicationService payments;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @Order(1)
    @DisplayName("渠道响应超时的扣款在用原幂等键重放后收口为成功，账单转已支付")
    void settlesUnknownChargeByReplay() {
        String subscriptionId = newSubscription();
        String invoiceId = issueInvoice(subscriptionId);
        bind(subscriptionId, "unknown_card");

        chargeJob.runAt(BASE);
        String orderNo = paymentOrderId(invoiceId);
        assertEquals("PAYING", payments.queryPayment(orderNo).status());
        assertEquals("OPEN", subscriptions.queryInvoice(invoiceId).status());

        // 还没安静够 10 分钟，不处理，避免与渠道回调抢同一张单
        resolveJob.runAt(BASE);
        assertEquals("PAYING", payments.queryPayment(orderNo).status());

        ChargeUnknownResolveJob.ResolveRunSummary summary = resolveJob.runAt(READY);

        assertTrue(summary.settled() >= 1, "至少收口一笔成功: " + summary);
        PaymentApplicationService.PaymentDetail settled = payments.queryPayment(orderNo);
        assertEquals("SUCCEEDED", settled.status());
        assertNotNull(settled.channelTradeNo());
        InvoiceDetail invoice = subscriptions.queryInvoice(invoiceId);
        assertEquals("PAID", invoice.status());
        assertEquals(orderNo, invoice.paymentOrderId());
        assertEquals("ACTIVE", subscriptions.querySubscription(subscriptionId).status());
        // 重放沿用原幂等键与首次尝试序号，没有换键重扣
        assertEquals("PAY-" + invoiceId + "-A1", idempotencyKey(orderNo));
        assertNotNull(paymentMethodId(orderNo));
    }

    @Test
    @Order(2)
    @DisplayName("超过重放窗口的未知单不再重放，改用渠道只读回查收口为成功")
    void recoversParkedChargeByLookup() {
        String subscriptionId = newSubscription();
        String invoiceId = issueInvoice(subscriptionId);
        bind(subscriptionId, "unknown_card");

        chargeJob.runAt(BASE);
        String orderNo = paymentOrderId(invoiceId);
        assertEquals("PAYING", payments.queryPayment(orderNo).status());

        ChargeUnknownResolveJob.ResolveRunSummary summary = resolveJob.runAt(BEYOND_WINDOW);

        assertTrue(summary.settled() >= 1, "回查应确认成功: " + summary);
        assertEquals("SUCCEEDED", payments.queryPayment(orderNo).status());
        assertEquals("PAID", subscriptions.queryInvoice(invoiceId).status());
        assertEquals(0, summary.parked(), "回查收敛后不应再有悬置单: " + summary);
        // 用的是渠道回查，不是重放：幂等键保持首次扣款的键
        assertEquals("PAY-" + invoiceId + "-A1", idempotencyKey(orderNo));
    }

    @Test
    @Order(3)
    @DisplayName("缺支付方式的未知单改为渠道只读回查，渠道无记录时保持支付中")
    void fallsBackToLookupWithoutPaymentMethod() {
        String subscriptionId = newSubscription();
        String invoiceId = issueInvoice(subscriptionId);
        String orderNo = insertUnknownChargeWithoutMethod(invoiceId, "now()");

        ChargeUnknownResolveJob.ResolveRunSummary summary = resolveJob.runAt(READY);

        assertTrue(summary.stillUnknown() >= 1, "渠道无记录应保持未知: " + summary);
        assertEquals("PAYING", payments.queryPayment(orderNo).status());
        assertEquals("OPEN", subscriptions.queryInvoice(invoiceId).status());
    }

    @Test
    @Order(4)
    @DisplayName("超过窗口且渠道侧无记录的未知单只计悬置，交人工核对")
    void parksParkedChargeWithoutChannelRecord() {
        String subscriptionId = newSubscription();
        String invoiceId = issueInvoice(subscriptionId);
        String orderNo = insertUnknownChargeWithoutMethod(invoiceId, "now() - interval '2 days'");

        ChargeUnknownResolveJob.ResolveRunSummary summary = resolveJob.runAt(READY);

        assertEquals(1, summary.parked(), "悬置计数应包含本单: " + summary);
        assertEquals("PAYING", payments.queryPayment(orderNo).status());
    }

    private String newSubscription() {
        return subscriptions.createSubscription(new CreateSubscriptionCommand(
                "C-" + UUID.randomUUID(), "PRO", 19900, "CNY", PERIOD_START, PERIOD_END, TRIAL_END));
    }

    private String issueInvoice(String subscriptionId) {
        return subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(DUE_AT));
    }

    private void bind(String subscriptionId, String token) {
        Map<String, Object> body = Map.of("provider", "fake", "token", token, "brand", "visa", "last4", "4242");
        ResponseEntity<Map> response =
                rest.postForEntity("/api/subscriptions/" + subscriptionId + "/payment-methods", body, Map.class);
        assertEquals(201, response.getStatusCode().value());
    }

    private String paymentOrderId(String invoiceId) {
        return jdbc.sql("SELECT id FROM payment_order WHERE invoice_id = :invoiceId ORDER BY created_at DESC LIMIT 1")
                .param("invoiceId", invoiceId)
                .query(String.class)
                .single();
    }

    private String idempotencyKey(String paymentOrderId) {
        return jdbc.sql("SELECT idempotency_key FROM payment_order WHERE id = :id")
                .param("id", paymentOrderId)
                .query(String.class)
                .single();
    }

    private String paymentMethodId(String paymentOrderId) {
        return jdbc.sql("SELECT payment_method_id FROM payment_order WHERE id = :id")
                .param("id", paymentOrderId)
                .query(String.class)
                .single();
    }

    /**
     * 模拟历史上落库的扣款单：停在 PAYING 但没有记录支付方式。
     *
     * @param updatedAtSql 更新时间表达式，用于把单做成「还在窗口内」或「已悬置」
     */
    private String insertUnknownChargeWithoutMethod(String invoiceId, String updatedAtSql) {
        String orderNo = "PO-LEGACY-" + UUID.randomUUID();
        String sql = "INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,"
                + " amount_minor, currency, status, provider, channel_trade_no,"
                + " refunded_minor, failure_reason, created_at, updated_at, invoice_id)"
                + " VALUES (:id, 'MRC-DEFAULT', :invoiceId, :idem, 19900, 'CNY', 'PAYING', 'fake', NULL,"
                + " 0, NULL, now(), " + updatedAtSql + ", :invoiceId)";
        jdbc.sql(sql)
                .param("id", orderNo)
                .param("invoiceId", invoiceId)
                .param("idem", "PAY-" + invoiceId + "-LEGACY")
                .update();
        return orderNo;
    }
}
