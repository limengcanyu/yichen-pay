package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.IssueInvoiceCommand;
import io.github.rock.yichen.pay.app.console.ConsoleQueryRepository;
import io.github.rock.yichen.pay.app.console.ConsoleViews;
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
 * 扣款停滞原因归因（ADR 0060）：投影层把「为什么停着不动」折叠成一个枚举，
 * 阶梯长度只配 1 档，方便在一两轮任务内走完「等待 → 耗尽」。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.billing.charge.retry-delays-days=1"
        })
@Testcontainers
class ChargeStallReasonIntegrationTest {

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
    private ConsoleQueryRepository consoleQueries;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("失败一次仍在阶梯内：归因为等自动重试")
    void reportsRetryWaitWithinLadder() {
        String subscriptionId = activeSubscription();
        String invoiceId = subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(DUE_AT));
        bind(subscriptionId, "fail_card");

        job.runAt(BASE);

        assertEquals("RETRY_WAIT", stallReason(invoiceId));
    }

    @Test
    @DisplayName("阶梯耗尽：归因为需人工介入")
    void reportsExhaustedAfterLadderBurned() {
        String subscriptionId = activeSubscription();
        String invoiceId = subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(DUE_AT));
        bind(subscriptionId, "fail_card");

        job.runAt(BASE);
        // 阶梯只有 1 档：第二次失败后 failed=2 > 1，再跑一轮就判定耗尽
        job.runAt(BASE.plus(2, ChronoUnit.DAYS));
        job.runAt(BASE.plus(4, ChronoUnit.DAYS));

        assertEquals("EXHAUSTED", stallReason(invoiceId));
    }

    @Test
    @DisplayName("失败后解绑支付方式：归因为缺支付方式，与阶梯名额无关")
    void reportsMissingPaymentMethod() {
        String subscriptionId = activeSubscription();
        String invoiceId = subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(DUE_AT));
        bind(subscriptionId, "fail_card");
        job.runAt(BASE);

        String methodId = activePaymentMethodId(subscriptionId);
        assertNotNull(methodId);
        ResponseEntity<Map> response = rest.exchange(
                "/api/payment-methods/" + methodId, org.springframework.http.HttpMethod.DELETE, null, Map.class);
        assertEquals(204, response.getStatusCode().value());

        assertEquals("NO_PAYMENT_METHOD", stallReason(invoiceId));
    }

    @Test
    @DisplayName("暂停优先于阶梯：暂停期间归因只提示恢复订阅")
    void pauseOutranksLadderReason() {
        String subscriptionId = activeSubscription();
        String invoiceId = subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(DUE_AT));
        bind(subscriptionId, "fail_card");
        job.runAt(BASE);
        assertEquals("RETRY_WAIT", stallReason(invoiceId));

        subscriptions.pauseSubscription(subscriptionId);

        assertEquals("PAUSED", stallReason(invoiceId));
    }

    /** 取该账单最新一条扣款尝试的停滞原因。 */
    private String stallReason(String invoiceId) {
        ConsoleViews.PageResponse<ConsoleViews.ChargeAttemptRow> page =
                consoleQueries.listChargeAttempts(null, invoiceId, null, 0, 10);
        // 阶梯每档都留一条失败单，这里只看最新一条
        assertEquals(true, page.items().size() >= 1);
        return page.items().getFirst().stallReason();
    }

    private String activePaymentMethodId(String subscriptionId) {
        return jdbc.sql("SELECT id FROM subscription_payment_method WHERE subscription_id = :id AND status = 'ACTIVE'")
                .param("id", subscriptionId)
                .query(String.class)
                .optional()
                .orElse(null);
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
}
