package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.billing.PaymentMethodApplicationService.BindCommand;
import io.github.rock.yichen.pay.app.billing.TrialExpiryJob.TrialRunSummary;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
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
 * 试用到期收口（ADR 0050）：到期出账、有卡交给扣款任务、无卡宽限后转 PAST_DUE。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.billing.trial-grace-days=14"
        })
@Testcontainers
class TrialExpiryJobIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final Instant CREATED_AT = BASE.minus(60, ChronoUnit.DAYS);
    private static final Instant PERIOD_START = BASE.minus(10, ChronoUnit.DAYS);
    private static final Instant PERIOD_END = BASE.plus(20, ChronoUnit.DAYS);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private TrialExpiryJob job;

    @Autowired
    private SubscriptionChargeJob chargeJob;

    @Autowired
    private SubscriptionApplicationService subscriptions;

    @Autowired
    private PaymentMethodApplicationService paymentMethods;

    @Autowired
    private JdbcClient jdbc;

    /** 任务扫全表，先清掉其它用例留下的到期试用订阅，保证计数断言可重复。 */
    @BeforeEach
    void resetTrialing() {
        jdbc.sql("UPDATE subscription SET status = 'CANCELED', updated_at = now() WHERE status = 'TRIALING'")
                .update();
    }

    @Test
    @DisplayName("试用到期有支付方式：出账并保持 TRIALING，账单到期时间取当前时刻")
    void invoicesTrialingWithPaymentMethod() {
        String subscriptionId = newSubscription(BASE.minus(1, ChronoUnit.DAYS));
        bindCard(subscriptionId);

        TrialRunSummary summary = job.runAt(BASE);

        assertEquals(1, summary.invoiced());
        assertEquals(0, summary.pastDue());
        assertEquals("TRIALING", subscriptions.querySubscription(subscriptionId).status());
        Map<String, Object> invoice = onlyInvoice(subscriptionId);
        assertEquals("OPEN", invoice.get("status"));
        assertEquals(BASE, ((java.sql.Timestamp) invoice.get("due_at")).toInstant());
    }

    @Test
    @DisplayName("试用到期有支付方式：扣款任务当轮扣款成功，订阅转 ACTIVE、账单已支付")
    void chargesAndActivatesAfterTrial() {
        String subscriptionId = newSubscription(BASE.minus(1, ChronoUnit.DAYS));
        bindCard(subscriptionId);
        job.runAt(BASE);

        SubscriptionChargeJob.ChargeRunSummary chargeSummary = chargeJob.runAt(BASE);

        assertEquals(1, chargeSummary.charged());
        assertEquals("ACTIVE", subscriptions.querySubscription(subscriptionId).status());
        assertEquals("PAID", onlyInvoice(subscriptionId).get("status"));
    }

    @Test
    @DisplayName("试用到期没有支付方式：宽限期内出账并保持 TRIALING")
    void keepsTrialingWithinGraceWithoutCard() {
        String subscriptionId = newSubscription(BASE.minus(3, ChronoUnit.DAYS));

        TrialRunSummary summary = job.runAt(BASE);

        assertEquals(1, summary.invoiced());
        assertEquals(1, summary.grace());
        assertEquals(0, summary.pastDue());
        assertEquals("TRIALING", subscriptions.querySubscription(subscriptionId).status());
        assertEquals("OPEN", onlyInvoice(subscriptionId).get("status"));
    }

    @Test
    @DisplayName("试用到期超过宽限期仍没有支付方式：订阅转 PAST_DUE，账单保持待支付")
    void marksPastDueBeyondGraceWithoutCard() {
        String subscriptionId = newSubscription(BASE.minus(20, ChronoUnit.DAYS));

        TrialRunSummary summary = job.runAt(BASE);

        assertEquals(1, summary.pastDue());
        assertEquals("PAST_DUE", subscriptions.querySubscription(subscriptionId).status());
        assertEquals("OPEN", onlyInvoice(subscriptionId).get("status"));
    }

    @Test
    @DisplayName("重复执行不重复出账，已过期的订阅只保留一张当前账期账单")
    void doesNotIssueDuplicateInvoice() {
        String subscriptionId = newSubscription(BASE.minus(2, ChronoUnit.DAYS));
        job.runAt(BASE);

        TrialRunSummary second = job.runAt(BASE);

        assertEquals(1, second.invoiced());
        assertEquals(0, second.pastDue());
        assertEquals(
                1,
                jdbc.sql("SELECT COUNT(*) FROM invoice WHERE subscription_id = :id")
                        .param("id", subscriptionId)
                        .query(Long.class)
                        .single());
        assertTrue(second.failed() == 0);
    }

    /** 直接落一条试用已到期的订阅：聚合要求 {@code trialEnd > createdAt}，已过期的试用只能走 SQL 造。 */
    private String newSubscription(Instant trialEnd) {
        String id = "SUB-" + UUID.randomUUID();
        jdbc.sql(
                        """
                        INSERT INTO subscription (
                            id, customer_id, plan_code, amount_minor, currency, status,
                            current_period_start, current_period_end, trial_end, cancel_at_period_end,
                            created_at, updated_at, version, merchant_id)
                        VALUES (
                            :id, :customerId, 'PRO', 19900, 'CNY', 'TRIALING',
                            :periodStart, :periodEnd, :trialEnd, false,
                            :createdAt, :createdAt, 0, 'MRC-DEFAULT')
                        """)
                .param("id", id)
                .param("customerId", "C-" + UUID.randomUUID())
                .param("periodStart", java.sql.Timestamp.from(PERIOD_START))
                .param("periodEnd", java.sql.Timestamp.from(PERIOD_END))
                .param("trialEnd", java.sql.Timestamp.from(trialEnd))
                .param("createdAt", java.sql.Timestamp.from(CREATED_AT))
                .update();
        return id;
    }

    private void bindCard(String subscriptionId) {
        paymentMethods.bind(subscriptionId, new BindCommand("fake", "tok_visa", "visa", "4242", 12, 2030));
    }

    private Map<String, Object> onlyInvoice(String subscriptionId) {
        List<Map<String, Object>> rows = jdbc.sql("SELECT status, due_at FROM invoice WHERE subscription_id = :id")
                .param("id", subscriptionId)
                .query()
                .listOfRows();
        assertEquals(1, rows.size());
        return rows.get(0);
    }
}
