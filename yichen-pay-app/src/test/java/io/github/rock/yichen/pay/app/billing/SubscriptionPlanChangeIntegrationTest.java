package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreatePlanCommand;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreateSubscriptionFromPlanCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.ChangePlanCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.InvoiceDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.SubscriptionDetail;
import io.github.rock.yichen.pay.core.billing.BillingPeriod;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.NoSuchElementException;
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
 * 换套餐（ADR 0051）：试用期立即生效，正常计费中降级下一账期生效（升级立即补差见
 * {@code UpgradeProrationIntegrationTest}），不产生退款。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"yichen.webhook.enabled=false", "yichen.refund.recovery-initial-delay-ms=3600000"})
@Testcontainers
class SubscriptionPlanChangeIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final BillingPeriod MONTH = BillingPeriod.months(1);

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
    private SubscriptionBillingJob billingJob;

    @Autowired
    private TrialExpiryJob trialExpiryJob;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("试用期内换套餐立即生效，试用到期按新金额出账")
    void appliesImmediatelyWhileTrialing() {
        String pro = newPlan("PRO", 9_900);
        String team = newPlan("TEAM", 19_900);
        String teamCode = plans.queryPlan(team, null).code();
        String subscriptionId = subscribe(pro);

        SubscriptionDetail changed = service.changePlan(subscriptionId, new ChangePlanCommand(team));

        assertEquals(teamCode, changed.planCode());
        assertEquals(19_900, changed.amountMinor());
        assertNull(changed.pendingPlanCode());

        // 试用到期：任务按订阅当前金额出账
        // 试用已结束：createdAt 一起前移，保证 trialEnd > createdAt 的聚合不变量仍成立
        jdbc.sql("UPDATE subscription SET trial_end = :trialEnd, created_at = :createdAt WHERE id = :id")
                .param("trialEnd", java.sql.Timestamp.from(BASE.minus(1, ChronoUnit.DAYS)))
                .param("createdAt", java.sql.Timestamp.from(BASE.minus(30, ChronoUnit.DAYS)))
                .param("id", subscriptionId)
                .update();
        trialExpiryJob.runAt(BASE);

        List<InvoiceDetail> invoices = service.listInvoices(subscriptionId, 10);
        assertEquals(1, invoices.size());
        assertEquals(19_900, invoices.get(0).amountMinor());
    }

    @Test
    @DisplayName("正常计费中降级登记到下一账期，推进后按新金额出账且不补差")
    void appliesAtNextPeriodForActiveSubscription() {
        String pro = newPlan("PRO", 9_900);
        String team = newPlan("TEAM", 19_900);
        String proCode = plans.queryPlan(pro, null).code();
        String teamCode = plans.queryPlan(team, null).code();
        String subscriptionId = subscribe(team);
        service.activateSubscription(subscriptionId);
        SubscriptionDetail before = service.querySubscription(subscriptionId);

        SubscriptionDetail changed = service.changePlan(subscriptionId, new ChangePlanCommand(pro));

        assertEquals(teamCode, changed.planCode());
        assertEquals(19_900, changed.amountMinor());
        assertEquals(proCode, changed.pendingPlanCode());
        assertEquals(9_900, changed.pendingAmountMinor());
        assertEquals(before.periodEnd(), changed.pendingEffectiveAt());
        assertTrue(service.listInvoices(subscriptionId, 10).isEmpty());

        billingJob.runAt(before.periodEnd());

        SubscriptionDetail after = service.querySubscription(subscriptionId);
        assertEquals(proCode, after.planCode());
        assertEquals(9_900, after.amountMinor());
        assertNull(after.pendingPlanCode());
        InvoiceDetail invoice = service.listInvoices(subscriptionId, 10).get(0);
        assertEquals(9_900, invoice.amountMinor());
        assertEquals("PERIOD", invoice.kind());
        assertEquals(before.periodEnd(), invoice.periodStart());
    }

    @Test
    @DisplayName("换到与当前等价的套餐被拒绝，套餐已归档也被拒绝")
    void rejectsSameOrArchivedPlan() {
        String pro = newPlan("PRO", 9_900);
        String legacy = newPlan("LEGACY", 4_900);
        String subscriptionId = subscribe(pro);
        plans.archivePlan(legacy, null);

        assertThrows(
                PlanChangeRejectedException.class,
                () -> service.changePlan(subscriptionId, new ChangePlanCommand(pro)));
        assertThrows(
                PlanChangeRejectedException.class,
                () -> service.changePlan(subscriptionId, new ChangePlanCommand(legacy)));
    }

    @Test
    @DisplayName("商户作用域之外换套餐按订阅不存在处理")
    void rejectsCrossMerchantChange() {
        String pro = newPlan("PRO", 9_900);
        String team = newPlan("TEAM", 19_900);
        String subscriptionId = subscribe(pro);

        assertThrows(
                NoSuchElementException.class,
                () -> service.changePlan(subscriptionId, new ChangePlanCommand(team), "MRC-OTHER"));
    }

    private String newPlan(String code, long amountMinor) {
        return plans.createPlan(
                new CreatePlanCommand(unique(code), code, amountMinor, "CNY", MONTH, 14), "MRC-DEFAULT");
    }

    private String subscribe(String planId) {
        String code = plans.queryPlan(planId, null).code();
        return plans.createSubscriptionFromPlan(
                new CreateSubscriptionFromPlanCommand(unique("C"), code, BASE), "MRC-DEFAULT", "MRC-DEFAULT");
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }
}
