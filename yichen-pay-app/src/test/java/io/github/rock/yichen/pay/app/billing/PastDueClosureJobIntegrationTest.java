package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.github.rock.yichen.pay.app.billing.PastDueClosureJob.ClosureRunSummary;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.IssueInvoiceCommand;
import io.github.rock.yichen.pay.core.billing.Subscription;
import io.github.rock.yichen.pay.core.port.SubscriptionRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
 * 逾期订阅收口（ADR 0039）：PAST_DUE 超过宽限期转 CANCELED，账单仍保持待支付。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.billing.past-due.grace-days=7"
        })
@Testcontainers
class PastDueClosureJobIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final Instant PERIOD_START = BASE.minus(40, ChronoUnit.DAYS);
    private static final Instant PERIOD_END = BASE.plus(20, ChronoUnit.DAYS);
    private static final Instant TRIAL_END = BASE.plus(5, ChronoUnit.DAYS);
    private static final Instant DUE_AT = BASE.minus(30, ChronoUnit.DAYS);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private PastDueClosureJob job;

    @Autowired
    private SubscriptionChargeJob chargeJob;

    @Autowired
    private SubscriptionApplicationService subscriptions;

    @Autowired
    private SubscriptionRepository subscriptionRepository;

    @Autowired
    private JdbcClient jdbc;

    /** 收口任务扫全表，先把其它用例留下的 PAST_DUE 收掉，保证计数断言可重复。 */
    @BeforeEach
    void resetPastDue() {
        jdbc.sql("UPDATE subscription SET status = 'CANCELED', updated_at = now() WHERE status = 'PAST_DUE'")
                .update();
    }

    @Test
    @DisplayName("逾期超过宽限期取消订阅，账单保持待支付")
    void cancelsPastDueBeyondGrace() {
        String subscriptionId = newSubscription();
        String invoiceId = subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(DUE_AT));
        markPastDue(subscriptionId, BASE.minus(10, ChronoUnit.DAYS));

        ClosureRunSummary summary = job.runAt(BASE);

        assertEquals(1, summary.canceled());
        assertEquals("CANCELED", subscriptions.querySubscription(subscriptionId).status());
        assertEquals("OPEN", subscriptions.queryInvoice(invoiceId).status());
    }

    @Test
    @DisplayName("宽限期内的逾期订阅保持不动")
    void keepsPastDueWithinGrace() {
        String subscriptionId = newSubscription();
        markPastDue(subscriptionId, BASE.minus(2, ChronoUnit.DAYS));

        ClosureRunSummary summary = job.runAt(BASE);

        assertEquals(0, summary.canceled());
        assertEquals("PAST_DUE", subscriptions.querySubscription(subscriptionId).status());
    }

    @Test
    @DisplayName("试用与正常订阅不受收口影响")
    void leavesNonPastDueUntouched() {
        String trialingId = newSubscription();
        String activeId = newSubscription();
        subscriptions.activateSubscription(activeId);

        ClosureRunSummary summary = job.runAt(BASE);

        assertEquals(0, summary.canceled());
        assertEquals("TRIALING", subscriptions.querySubscription(trialingId).status());
        assertEquals("ACTIVE", subscriptions.querySubscription(activeId).status());
    }

    @Test
    @DisplayName("订阅取消后其到期账单不再进入自动扣款扫描")
    void closedSubscriptionInvoiceIsNotCharged() {
        String subscriptionId = newSubscription();
        String invoiceId = subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(DUE_AT));
        markPastDue(subscriptionId, BASE.minus(10, ChronoUnit.DAYS));
        assertEquals(1, job.runAt(BASE).canceled());

        SubscriptionChargeJob.ChargeRunSummary chargeSummary = chargeJob.runAt(BASE);

        assertEquals(0, chargeSummary.scanned());
        assertEquals("OPEN", subscriptions.queryInvoice(invoiceId).status());
        assertFalse(chargeSummary.exhausted() > 0);
    }

    private String newSubscription() {
        return subscriptions.createSubscription(new CreateSubscriptionCommand(
                "C-" + UUID.randomUUID(), "PRO", 19900, "CNY", PERIOD_START, PERIOD_END, TRIAL_END));
    }

    /** 直接把订阅置为 PAST_DUE，并把 updated_at 落在指定时刻，模拟已经逾期一段时间。 */
    private void markPastDue(String subscriptionId, Instant at) {
        subscriptions.activateSubscription(subscriptionId);
        Subscription subscription =
                subscriptionRepository.findById(subscriptionId).orElseThrow();
        subscription.markPastDue(at);
        subscriptionRepository.update(subscription);
    }
}
