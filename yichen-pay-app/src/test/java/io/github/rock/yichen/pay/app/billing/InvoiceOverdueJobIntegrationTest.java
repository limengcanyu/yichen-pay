package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.IssueInvoiceCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.SubscriptionDetail;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"yichen.webhook.enabled=false", "yichen.refund.recovery-initial-delay-ms=3600000"})
@Testcontainers
class InvoiceOverdueJobIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final Instant PERIOD_START = BASE.minus(10, ChronoUnit.DAYS);
    private static final Instant PERIOD_END = BASE.plus(20, ChronoUnit.DAYS);
    private static final Instant TRIAL_END = BASE.plus(5, ChronoUnit.DAYS);
    /** 已过期的账单到期时间。 */
    private static final Instant PAST_DUE_AT = BASE.minus(1, ChronoUnit.DAYS);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private SubscriptionApplicationService service;

    @Autowired
    private InvoiceOverdueJob job;

    @Test
    @DisplayName("账单逾期把 ACTIVE 订阅置为 PAST_DUE，重复执行不再重复迁移")
    void marksSubscriptionPastDue() {
        String subscriptionId = service.createSubscription(new CreateSubscriptionCommand(
                "C-" + UUID.randomUUID(), "PRO", 8800, "CNY", PERIOD_START, PERIOD_END, TRIAL_END));
        service.activateSubscription(subscriptionId);
        service.issueInvoice(subscriptionId, new IssueInvoiceCommand(PAST_DUE_AT));

        InvoiceOverdueJob.OverdueRunSummary first = job.runAt(BASE);

        assertEquals(0, first.failed());
        SubscriptionDetail subscription = service.querySubscription(subscriptionId);
        assertEquals("PAST_DUE", subscription.status());

        InvoiceOverdueJob.OverdueRunSummary second = job.runAt(BASE);
        assertEquals(0, second.failed());
        assertEquals("PAST_DUE", service.querySubscription(subscriptionId).status());
    }

    @Test
    @DisplayName("未到期的账单不影响订阅状态")
    void ignoresInvoiceNotYetDue() {
        String subscriptionId = service.createSubscription(new CreateSubscriptionCommand(
                "C-" + UUID.randomUUID(), "PRO", 6600, "CNY", PERIOD_START, PERIOD_END, TRIAL_END));
        service.activateSubscription(subscriptionId);
        service.issueInvoice(subscriptionId, new IssueInvoiceCommand(PERIOD_END.plus(7, ChronoUnit.DAYS)));

        job.runAt(BASE);

        assertEquals("ACTIVE", service.querySubscription(subscriptionId).status());
    }

    @Test
    @DisplayName("试用中订阅不因账单逾期转为 PAST_DUE")
    void ignoresTrialingSubscription() {
        String subscriptionId = service.createSubscription(new CreateSubscriptionCommand(
                "C-" + UUID.randomUUID(), "PRO", 4400, "CNY", PERIOD_START, PERIOD_END, TRIAL_END));
        service.issueInvoice(subscriptionId, new IssueInvoiceCommand(PAST_DUE_AT));

        job.runAt(BASE);

        assertEquals("TRIALING", service.querySubscription(subscriptionId).status());
    }
}
