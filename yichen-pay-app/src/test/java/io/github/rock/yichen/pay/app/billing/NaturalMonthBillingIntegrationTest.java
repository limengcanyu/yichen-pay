package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreatePlanCommand;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreateSubscriptionFromPlanCommand;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.PlanDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.InvoiceDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.SubscriptionDetail;
import io.github.rock.yichen.pay.core.billing.BillingPeriod;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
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
 * 自然月账期端到端：建订阅按自然月推进，2 月被钳制到 28 号后，3 月回到锚定日 31 号（ADR 0049）。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"yichen.webhook.enabled=false", "yichen.refund.recovery-initial-delay-ms=3600000"})
@Testcontainers
class NaturalMonthBillingIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    /** 账期开始：1 月 31 日 10:30（上海），本位处没有时区歧义。 */
    private static final Instant PERIOD_START =
            LocalDateTime.of(2026, 1, 31, 10, 30).atZone(SHANGHAI).toInstant();

    /** 1 月 31 日加一个月被钳制到 2 月 28 日。 */
    private static final Instant FIRST_PERIOD_END =
            LocalDateTime.of(2026, 2, 28, 10, 30).atZone(SHANGHAI).toInstant();

    /** 锚定日 31 让 3 月账期回到 31 日。 */
    private static final Instant SECOND_PERIOD_END =
            LocalDateTime.of(2026, 3, 31, 10, 30).atZone(SHANGHAI).toInstant();

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private SubscriptionApplicationService subscriptions;

    @Autowired
    private PlanApplicationService plans;

    @Autowired
    private SubscriptionBillingJob job;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("自然月订阅按锚定日推进：1/31 起的账期先到 2/28，再到 3/31")
    void advancesByAnchorDay() {
        String subscriptionId = subscriptions.createSubscription(new CreateSubscriptionCommand(
                unique("C"),
                "PRO-MONTH",
                9900,
                "CNY",
                PERIOD_START,
                FIRST_PERIOD_END,
                Instant.now().plusSeconds(86_400),
                null,
                null,
                BillingPeriod.months(1),
                31));
        subscriptions.activateSubscription(subscriptionId);

        job.runAt(FIRST_PERIOD_END);

        SubscriptionDetail advanced = subscriptions.querySubscription(subscriptionId);
        assertEquals("ACTIVE", advanced.status());
        assertEquals(FIRST_PERIOD_END, advanced.periodStart());
        assertEquals(SECOND_PERIOD_END, advanced.periodEnd());
        assertEquals("MONTH", advanced.periodUnit());
        assertEquals(1, advanced.periodLength());
        assertEquals(31, advanced.periodAnchorDay());

        List<InvoiceDetail> invoices = subscriptions.listInvoices(subscriptionId, 50);
        assertEquals(1, invoices.size());
        assertEquals(FIRST_PERIOD_END, invoices.get(0).periodStart());
        assertEquals(SECOND_PERIOD_END, invoices.get(0).periodEnd());
    }

    @Test
    @DisplayName("按月套餐建订阅：账期结束按自然月钳制，并把账期规则抄进订阅")
    void subscriptionFromMonthlyPlanCopiesPeriod() {
        String merchantId = "MRC-" + UUID.randomUUID();
        seedMerchant(merchantId);
        String planCode = "MON-" + UUID.randomUUID();
        plans.createPlan(
                new CreatePlanCommand(planCode, "月付套餐", 19900, "CNY", BillingPeriod.months(1), 14), merchantId);

        String subscriptionId = plans.createSubscriptionFromPlan(
                new CreateSubscriptionFromPlanCommand(unique("C"), planCode, PERIOD_START), merchantId, merchantId);

        SubscriptionDetail detail = subscriptions.querySubscription(subscriptionId, merchantId);
        assertEquals(PERIOD_START, detail.periodStart());
        assertEquals(FIRST_PERIOD_END, detail.periodEnd());
        assertEquals("MONTH", detail.periodUnit());
        assertEquals(1, detail.periodLength());
        assertEquals(31, detail.periodAnchorDay());

        PlanDetail plan =
                plans.queryPlan(detail.planCode().isEmpty() ? "" : planIdOf(merchantId, planCode), merchantId);
        assertEquals("MONTH", plan.periodUnit());
        assertEquals(1, plan.periodLength());
    }

    private String planIdOf(String merchantId, String code) {
        return jdbc.sql("SELECT id FROM plan WHERE merchant_id = :merchantId AND code = :code")
                .param("merchantId", merchantId)
                .param("code", code)
                .query(String.class)
                .single();
    }

    private void seedMerchant(String id) {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", id)
                .param("code", id.toLowerCase())
                .param("name", "自然月商户 " + id)
                .update();
    }

    private String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }
}
