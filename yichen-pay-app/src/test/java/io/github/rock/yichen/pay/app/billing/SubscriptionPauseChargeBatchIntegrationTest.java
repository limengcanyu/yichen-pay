package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.IssueInvoiceCommand;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 暂停订阅的账单不占扣款扫描批位（ADR 0058）：批大小为 1 时，最早的暂停账单不能挡住正常账单。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.billing.charge.batch-size=1"
        })
@Testcontainers
class SubscriptionPauseChargeBatchIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final Instant PERIOD_START = BASE.minus(10, ChronoUnit.DAYS);
    private static final Instant PERIOD_END = BASE.plus(20, ChronoUnit.DAYS);
    private static final Instant TRIAL_END = BASE.plus(5, ChronoUnit.DAYS);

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

    @Test
    @DisplayName("批大小为 1 时更早的暂停账单不占位，正常账单照常扣款")
    void pausedInvoiceDoesNotOccupyBatch() {
        String pausedSubscription = activeSubscription();
        String pausedInvoice =
                subscriptions.issueInvoice(pausedSubscription, new IssueInvoiceCommand(BASE.minus(5, ChronoUnit.DAYS)));
        bind(pausedSubscription, "tok_visa");
        subscriptions.pauseSubscription(pausedSubscription);

        String activeSubscription = activeSubscription();
        String activeInvoice =
                subscriptions.issueInvoice(activeSubscription, new IssueInvoiceCommand(BASE.minus(1, ChronoUnit.DAYS)));
        bind(activeSubscription, "tok_visa");

        SubscriptionChargeJob.ChargeRunSummary summary = job.runAt(BASE);

        assertEquals(1, summary.scanned());
        assertEquals(1, summary.charged());
        assertEquals("PAID", subscriptions.queryInvoice(activeInvoice).status());
        assertEquals("OPEN", subscriptions.queryInvoice(pausedInvoice).status());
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
