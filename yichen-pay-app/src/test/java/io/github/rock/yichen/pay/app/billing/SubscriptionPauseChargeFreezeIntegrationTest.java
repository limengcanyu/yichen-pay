package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.InvoiceDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.IssueInvoiceCommand;
import io.github.rock.yichen.pay.app.console.ConsoleQueryRepository;
import io.github.rock.yichen.pay.app.console.ConsoleViews;
import io.github.rock.yichen.pay.core.port.PaymentOrderRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
 * 暂停冻结扣款（ADR 0058）：暂停期间不扣款、不消耗阶梯，恢复后按剩余阶梯继续；人工重扣也要被拒。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"yichen.webhook.enabled=false", "yichen.refund.recovery-initial-delay-ms=3600000"})
@Testcontainers
class SubscriptionPauseChargeFreezeIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final Instant PERIOD_START = BASE.minus(10, ChronoUnit.DAYS);
    private static final Instant PERIOD_END = BASE.plus(20, ChronoUnit.DAYS);
    private static final Instant TRIAL_END = BASE.plus(5, ChronoUnit.DAYS);
    private static final Instant DUE_AT = BASE.minus(2, ChronoUnit.DAYS);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private SubscriptionChargeJob job;

    @Autowired
    private SubscriptionApplicationService subscriptions;

    @Autowired
    private ChargeAttemptRetryService retryService;

    @Autowired
    private PaymentOrderRepository paymentOrders;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ConsoleQueryRepository consoleQueries;

    @Test
    @DisplayName("暂停期间到期账单不扣款，恢复后按原账单扣款成功")
    void freezesChargeWhilePausedThenChargesAfterResume() {
        String subscriptionId = activeSubscription();
        String invoiceId = subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(DUE_AT));
        bind(subscriptionId, "tok_visa");

        subscriptions.pauseSubscription(subscriptionId);
        SubscriptionChargeJob.ChargeRunSummary pausedRun = job.runAt(BASE);

        InvoiceDetail frozen = subscriptions.queryInvoice(invoiceId);
        assertEquals("OPEN", frozen.status());
        assertNull(frozen.paymentOrderId());
        assertEquals("PAUSED", subscriptions.querySubscription(subscriptionId).status());
        assertEquals(0, pausedRun.charged());

        subscriptions.resumeSubscription(subscriptionId);
        assertEquals("ACTIVE", subscriptions.querySubscription(subscriptionId).status());

        SubscriptionChargeJob.ChargeRunSummary resumedRun = job.runAt(BASE);

        InvoiceDetail paid = subscriptions.queryInvoice(invoiceId);
        assertEquals("PAID", paid.status());
        assertNotNull(paid.paymentOrderId());
        assertTrue(paid.paymentOrderId().startsWith("PO-"));
        assertEquals(1, resumedRun.charged());
        // 恢复后的扣款仍是同一张账单的第一次尝试序号
        assertEquals("PAY-" + invoiceId + "-A1", orderKey(paid.paymentOrderId()));
    }

    @Test
    @DisplayName("暂停期间不消耗扣款阶梯，人工重扣被拒")
    void keepsLadderUntouchedAndRejectsManualRetry() {
        String subscriptionId = activeSubscription();
        String invoiceId = subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(DUE_AT));
        bind(subscriptionId, "fail_card");

        job.runAt(BASE);
        assertEquals(1, failedAttempts(invoiceId));
        // 失败单不会回写到 invoice.payment_order_id，按账单反查最近一条
        String failedOrderId = jdbc.sql(
                        "SELECT id FROM payment_order WHERE invoice_id = :id ORDER BY created_at DESC LIMIT 1")
                .param("id", invoiceId)
                .query(String.class)
                .single();
        assertNotNull(failedOrderId);

        subscriptions.pauseSubscription(subscriptionId);

        // 间隔已过（阶梯第 1 档 1 天），但暂停中不产生新尝试
        SubscriptionChargeJob.ChargeRunSummary pausedRun = job.runAt(BASE.plus(2, ChronoUnit.DAYS));
        assertEquals(1, failedAttempts(invoiceId));
        assertEquals(0, pausedRun.failed());

        // 人工重扣走同一个用例，暂停中同样拒绝
        ChargeNotRetryableException error =
                assertThrows(ChargeNotRetryableException.class, () -> retryService.retry(failedOrderId));
        assertTrue(error.getMessage().contains("已暂停"), error.getMessage());
    }

    @Test
    @DisplayName("扣款尝试列表透出订阅状态，暂停时运营能看出被冻结（ADR 0059）")
    void chargeAttemptsExposeSubscriptionStatus() {
        String subscriptionId = activeSubscription();
        String invoiceId = subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(DUE_AT));
        bind(subscriptionId, "fail_card");

        job.runAt(BASE);
        assertEquals("ACTIVE", pauseFlag(invoiceId));

        subscriptions.pauseSubscription(subscriptionId);
        assertEquals("PAUSED", pauseFlag(invoiceId));
    }

    private String pauseFlag(String invoiceId) {
        ConsoleViews.PageResponse<ConsoleViews.ChargeAttemptRow> page =
                consoleQueries.listChargeAttempts("FAILED", invoiceId, null, 0, 10);
        assertEquals(1, page.items().size());
        return page.items().getFirst().subscriptionStatus();
    }

    private String activeSubscription() {
        String subscriptionId = subscriptions.createSubscription(new CreateSubscriptionCommand(
                "C-" + UUID.randomUUID(), "PRO", 19900, "CNY", PERIOD_START, PERIOD_END, TRIAL_END));
        subscriptions.activateSubscription(subscriptionId);
        return subscriptionId;
    }

    private void bind(String subscriptionId, String token) {
        Map<String, Object> body = Map.of("provider", "fake", "token", token, "brand", "visa", "last4", "4242");
        ResponseEntity<Map> response =
                rest.postForEntity("/api/subscriptions/" + subscriptionId + "/payment-methods", body, Map.class);
        assertEquals(201, response.getStatusCode().value());
    }

    private int failedAttempts(String invoiceId) {
        return paymentOrders.chargeFailureStats(invoiceId).orElseThrow().failedAttempts();
    }

    /** 从支付单表读幂等键，验证恢复后没有换序号。 */
    private String orderKey(String paymentOrderId) {
        return paymentOrders.findById(paymentOrderId).orElseThrow().idempotencyKey();
    }
}
