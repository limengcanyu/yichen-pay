package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.InvoiceDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.SubscriptionDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionBillingJob.BillingRunSummary;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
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
class SubscriptionBillingJobIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    /** 与数据库精度对齐：PostgreSQL 只存微秒，纳秒会被截断。 */
    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    /** 已到期的 30 天账期。 */
    private static final Instant PERIOD_START = BASE.minus(40, ChronoUnit.DAYS);

    private static final Instant PERIOD_END = BASE.minus(10, ChronoUnit.DAYS);
    private static final Instant TRIAL_END = BASE.plus(1, ChronoUnit.DAYS);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private SubscriptionApplicationService service;

    @Autowired
    private SubscriptionBillingJob job;

    @Test
    @DisplayName("到期订阅推进等长账期并按新账期出账")
    void advancesPeriodAndIssuesInvoice() {
        String subscriptionId = createActiveSubscription(9900);

        BillingRunSummary summary = job.runAt(BASE);
        assertEquals(0, summary.failed());

        SubscriptionDetail subscription = service.querySubscription(subscriptionId);
        assertEquals("ACTIVE", subscription.status());
        assertEquals(PERIOD_END, subscription.periodStart());
        assertEquals(PERIOD_END.plus(30, ChronoUnit.DAYS), subscription.periodEnd());

        List<InvoiceDetail> invoices = service.listInvoices(subscriptionId, 50);
        assertEquals(1, invoices.size());
        InvoiceDetail invoice = invoices.get(0);
        assertEquals("OPEN", invoice.status());
        assertEquals(9900, invoice.amountMinor());
        assertEquals(PERIOD_END, invoice.periodStart());
        assertEquals(PERIOD_END.plus(30, ChronoUnit.DAYS), invoice.periodEnd());
        assertEquals(PERIOD_END.plus(37, ChronoUnit.DAYS), invoice.dueAt());
    }

    @Test
    @DisplayName("重复执行不重复推进账期或重复出账")
    void rerunDoesNotDuplicateInvoice() {
        String subscriptionId = createActiveSubscription(5000);

        job.runAt(BASE);
        SubscriptionDetail afterFirst = service.querySubscription(subscriptionId);
        BillingRunSummary second = job.runAt(BASE);

        SubscriptionDetail afterSecond = service.querySubscription(subscriptionId);
        assertEquals(afterFirst.periodStart(), afterSecond.periodStart());
        assertEquals(afterFirst.periodEnd(), afterSecond.periodEnd());
        assertEquals(1, service.listInvoices(subscriptionId, 50).size());
        assertTrue(second.failed() == 0);
    }

    @Test
    @DisplayName("登记到期取消的订阅在账期结束时取消且不出账")
    void cancelsAtPeriodEndWithoutInvoice() {
        String subscriptionId = createActiveSubscription(3000);
        service.cancelSubscription(subscriptionId);

        job.runAt(BASE);

        SubscriptionDetail subscription = service.querySubscription(subscriptionId);
        assertEquals("CANCELED", subscription.status());
        assertTrue(subscription.cancelAtPeriodEnd());
        assertEquals(0, service.listInvoices(subscriptionId, 50).size());
    }

    @Test
    @DisplayName("试用中订阅不参与自动推进")
    void ignoresTrialingSubscription() {
        String subscriptionId = service.createSubscription(
                new CreateSubscriptionCommand(unique("C"), "PRO", 2000, "CNY", PERIOD_START, PERIOD_END, TRIAL_END));

        job.runAt(BASE);

        SubscriptionDetail subscription = service.querySubscription(subscriptionId);
        assertEquals("TRIALING", subscription.status());
        assertEquals(PERIOD_START, subscription.periodStart());
        assertEquals(0, service.listInvoices(subscriptionId, 50).size());
    }

    private String createActiveSubscription(long amountMinor) {
        String id = service.createSubscription(new CreateSubscriptionCommand(
                unique("C"), "PRO", amountMinor, "CNY", PERIOD_START, PERIOD_END, TRIAL_END));
        service.activateSubscription(id);
        return id;
    }

    private String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }
}
