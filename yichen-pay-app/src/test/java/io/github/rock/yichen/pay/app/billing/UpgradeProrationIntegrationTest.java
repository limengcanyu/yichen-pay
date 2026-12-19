package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.billing.PaymentMethodApplicationService.BindCommand;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreatePlanCommand;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreateSubscriptionFromPlanCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.ChangePlanCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.InvoiceDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.PlanChangeQuote;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.SubscriptionDetail;
import io.github.rock.yichen.pay.core.billing.BillingPeriod;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 升级立即生效并按剩余时间补差（ADR 0052）：补差账单独立、账期从变更时刻起、当轮被扣款任务命中。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"yichen.webhook.enabled=false", "yichen.refund.recovery-initial-delay-ms=3600000"})
@Testcontainers
class UpgradeProrationIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    /** 账期 30 天，升级时刻固定在正中间，补差应正好是差额的一半。 */
    private static final Instant START = Instant.parse("2026-12-01T00:00:00Z");

    private static final Instant MID = START.plusSeconds(15 * 24 * 3600);
    private static final Instant END = START.plusSeconds(30 * 24 * 3600);
    private static final BillingPeriod MONTH_30_DAYS = BillingPeriod.days(30);

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(MID, ZoneOffset.UTC);
        }
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private SubscriptionApplicationService service;

    @Autowired
    private PlanApplicationService plans;

    @Autowired
    private PaymentMethodApplicationService paymentMethods;

    @Autowired
    private SubscriptionChargeJob chargeJob;

    @Test
    @DisplayName("正常计费中升级立即生效，并按剩余一半时间补差一半差额")
    void upgradesImmediatelyWithProration() {
        String pro = newPlan("PRO", 9_900);
        String team = newPlan("TEAM", 19_900);
        String subscriptionId = subscribe(pro);
        service.activateSubscription(subscriptionId);

        SubscriptionDetail changed = service.changePlan(subscriptionId, new ChangePlanCommand(team));

        assertEquals(19_900, changed.amountMinor());
        assertNull(changed.pendingPlanCode());
        assertEquals(END, changed.periodEnd());

        InvoiceDetail proration = onlyInvoice(subscriptionId);
        assertEquals("PRORATION", proration.kind());
        // (19900 - 9900) / 2 = 5000
        assertEquals(5_000, proration.amountMinor());
        assertEquals(MID, proration.periodStart());
        assertEquals(END, proration.periodEnd());
        assertEquals(MID, proration.dueAt());
        assertEquals("OPEN", proration.status());
    }

    @Test
    @DisplayName("补差账单当轮被扣款任务命中并置为已支付")
    void prorationInvoiceGetsCharged() {
        String pro = newPlan("PRO", 9_900);
        String team = newPlan("TEAM", 19_900);
        String subscriptionId = subscribe(pro);
        service.activateSubscription(subscriptionId);
        paymentMethods.bind(subscriptionId, new BindCommand("fake", "tok_visa", "visa", "4242", 12, 2030));

        service.changePlan(subscriptionId, new ChangePlanCommand(team));
        chargeJob.runAt(MID);

        InvoiceDetail proration = onlyInvoice(subscriptionId);
        assertEquals("PRORATION", proration.kind());
        assertEquals("PAID", proration.status());
        assertEquals(5_000, proration.amountMinor());
    }

    @Test
    @DisplayName("降级仍登记到下一账期，不产生补差账单")
    void downgradeStaysScheduled() {
        String pro = newPlan("PRO", 9_900);
        String team = newPlan("TEAM", 19_900);
        String proCode = plans.queryPlan(pro, null).code();
        String subscriptionId = subscribe(team);
        service.activateSubscription(subscriptionId);

        SubscriptionDetail changed = service.changePlan(subscriptionId, new ChangePlanCommand(pro));

        assertEquals(19_900, changed.amountMinor());
        assertEquals(proCode, changed.pendingPlanCode());
        assertTrue(service.listInvoices(subscriptionId, 10).isEmpty());
    }

    @Test
    @DisplayName("报价：升级返回立即生效与补差，降级返回下一账期且不补差")
    void quotesUpgradeAndDowngrade() {
        String pro = newPlan("PRO", 9_900);
        String team = newPlan("TEAM", 19_900);
        String subscriptionId = subscribe(pro);
        service.activateSubscription(subscriptionId);

        PlanChangeQuote upgrade = service.quotePlanChange(subscriptionId, team);
        assertEquals("NOW", upgrade.effective());
        assertEquals(5_000, upgrade.prorationAmountMinor());
        assertEquals(9_900, upgrade.currentAmountMinor());
        assertEquals(19_900, upgrade.newAmountMinor());
        assertEquals(MID, upgrade.effectiveAt());

        String teamSubscription = subscribe(team);
        service.activateSubscription(teamSubscription);
        PlanChangeQuote downgrade = service.quotePlanChange(teamSubscription, pro);
        assertEquals("NEXT_PERIOD", downgrade.effective());
        assertEquals(0, downgrade.prorationAmountMinor());
        assertEquals(END, downgrade.effectiveAt());
    }

    @Test
    @DisplayName("升级成功后再次提交同一目标套餐按等价处理拒绝")
    void rejectsRepeatedUpgrade() {
        String pro = newPlan("PRO", 9_900);
        String team = newPlan("TEAM", 19_900);
        String subscriptionId = subscribe(pro);
        service.activateSubscription(subscriptionId);
        service.changePlan(subscriptionId, new ChangePlanCommand(team));

        assertThrows(
                PlanChangeRejectedException.class,
                () -> service.changePlan(subscriptionId, new ChangePlanCommand(team)));
    }

    private InvoiceDetail onlyInvoice(String subscriptionId) {
        List<InvoiceDetail> invoices = service.listInvoices(subscriptionId, 10);
        assertEquals(1, invoices.size());
        return invoices.get(0);
    }

    private String newPlan(String code, long amountMinor) {
        return plans.createPlan(
                new CreatePlanCommand(unique(code), code, amountMinor, "CNY", MONTH_30_DAYS, 14), "MRC-DEFAULT");
    }

    private String subscribe(String planId) {
        String code = plans.queryPlan(planId, null).code();
        return plans.createSubscriptionFromPlan(
                new CreateSubscriptionFromPlanCommand(unique("C"), code, START), "MRC-DEFAULT", "MRC-DEFAULT");
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }
}
