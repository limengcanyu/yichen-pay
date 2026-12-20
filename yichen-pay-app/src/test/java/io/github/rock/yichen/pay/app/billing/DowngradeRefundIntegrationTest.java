package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.PaymentApplicationService.RefundCommand;
import io.github.rock.yichen.pay.app.billing.PaymentMethodApplicationService.BindCommand;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreatePlanCommand;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreateSubscriptionFromPlanCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.ChangePlanCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.InvoiceDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.IssueInvoiceCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.PlanChangeQuote;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.SubscriptionDetail;
import io.github.rock.yichen.pay.core.billing.BillingPeriod;
import io.github.rock.yichen.pay.core.money.Money;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 降级立即生效并按剩余时间退差价（ADR 0054）：只有当期账单已支付才立即降级并退款，
 * 未支付沿用期末登记；退款走既有两阶段退款链路。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"yichen.webhook.enabled=false", "yichen.refund.recovery-initial-delay-ms=3600000"})
@Testcontainers
class DowngradeRefundIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    /** 账期 30 天，降级时刻固定在正中间，退款正好是差额的一半。 */
    private static final Instant START = Instant.parse("2026-12-01T00:00:00Z");

    private static final Instant MID = START.plusSeconds(15 * 24 * 3600);
    private static final Instant END = START.plusSeconds(30 * 24 * 3600);
    private static final BillingPeriod MONTH_30_DAYS = BillingPeriod.days(30);
    private static final Currency CNY = Currency.getInstance("CNY");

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
    private io.github.rock.yichen.pay.app.PaymentApplicationService payments;

    @Autowired
    private SubscriptionChargeJob chargeJob;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("当期账单已支付时降级立即生效，并按剩余一半时间退一半差价")
    void downgradesImmediatelyWithRefund() {
        String pro = newPlan("PRO", 9_900);
        String team = newPlan("TEAM", 19_900);
        String subscriptionId = subscribe(team);
        service.activateSubscription(subscriptionId);
        InvoiceDetail paid = paidPeriodInvoice(subscriptionId);

        SubscriptionDetail changed = service.changePlan(subscriptionId, new ChangePlanCommand(pro));

        assertEquals(9_900, changed.amountMinor());
        assertNull(changed.pendingPlanCode());
        assertEquals(END, changed.periodEnd());
        // 账单不重开：仍是原金额、原状态
        InvoiceDetail untouched = service.listInvoices(subscriptionId, 10).get(0);
        assertEquals(paid.id(), untouched.id());
        assertEquals(19_900, untouched.amountMinor());
        assertEquals("PAID", untouched.status());

        Map<String, Object> refund = onlyRefund(paid.paymentOrderId());
        // (19900 - 9900) / 2 = 5000
        assertEquals(5_000L, ((Number) refund.get("amount_minor")).longValue());
        assertEquals("SUCCEEDED", refund.get("status"));
        // 幂等键按「账单 + 目标价目」拼装，重复提交同一降级不会重复退款
        assertTrue(((String) refund.get("idempotency_key")).startsWith("PLAN-" + paid.id() + "-"));
        assertEquals(
                5_000L,
                jdbc.sql("SELECT refunded_minor FROM payment_order WHERE id = ?")
                        .param(paid.paymentOrderId())
                        .query(Long.class)
                        .single());
    }

    @Test
    @DisplayName("当期账单未支付时仍登记到下一账期，不产生退款")
    void scheduleOnlyWhenInvoiceUnpaid() {
        String pro = newPlan("PRO", 9_900);
        String team = newPlan("TEAM", 19_900);
        String proCode = plans.queryPlan(pro, null).code();
        String subscriptionId = subscribe(team);
        service.activateSubscription(subscriptionId);
        InvoiceDetail open = paidPeriodInvoice(subscriptionId, false);

        SubscriptionDetail changed = service.changePlan(subscriptionId, new ChangePlanCommand(pro));

        assertEquals(19_900, changed.amountMinor());
        assertEquals(proCode, changed.pendingPlanCode());
        assertEquals("OPEN", open.status());
        assertTrue(listRefundsBySubscription(subscriptionId).isEmpty());
    }

    @Test
    @DisplayName("可退余额不足以覆盖差价时拒绝降级，订阅与账单都不动")
    void rejectsWhenRefundableBalanceIsShort() {
        String pro = newPlan("PRO", 9_900);
        String team = newPlan("TEAM", 19_900);
        String subscriptionId = subscribe(team);
        service.activateSubscription(subscriptionId);
        InvoiceDetail paid = paidPeriodInvoice(subscriptionId);

        // 先人工部分退款 150 元，剩 49 元可退，不够降级要退的 50 元
        payments.refund(new RefundCommand(
                "MRC-DEFAULT",
                paid.paymentOrderId(),
                Money.ofMinor(15_000, CNY),
                "PRE-PARTIAL-" + paid.id(),
                "人工部分退款"));

        PlanChangeRejectedException error = assertThrows(
                PlanChangeRejectedException.class,
                () -> service.changePlan(subscriptionId, new ChangePlanCommand(pro)));

        assertTrue(error.getMessage().contains("可退余额不足"));
        SubscriptionDetail unchanged = service.querySubscription(subscriptionId);
        assertEquals(19_900, unchanged.amountMinor());
        assertNull(unchanged.pendingPlanCode());
        assertEquals(1, listRefundsBySubscription(subscriptionId).size());
    }

    @Test
    @DisplayName("报价区分立即退款与下一账期生效")
    void quotesRefundOrNextPeriod() {
        String pro = newPlan("PRO", 9_900);
        String team = newPlan("TEAM", 19_900);
        String subscriptionId = subscribe(team);
        service.activateSubscription(subscriptionId);

        PlanChangeQuote unpaid = service.quotePlanChange(subscriptionId, pro);
        assertEquals("NEXT_PERIOD", unpaid.effective());
        assertEquals(0, unpaid.refundAmountMinor());
        assertEquals(0, unpaid.prorationAmountMinor());
        assertEquals(END, unpaid.effectiveAt());

        paidPeriodInvoice(subscriptionId);

        PlanChangeQuote paid = service.quotePlanChange(subscriptionId, pro);
        assertEquals("NOW_REFUND", paid.effective());
        assertEquals(5_000, paid.refundAmountMinor());
        assertEquals(0, paid.prorationAmountMinor());
        assertEquals(19_900, paid.currentAmountMinor());
        assertEquals(9_900, paid.newAmountMinor());
        assertEquals(MID, paid.effectiveAt());
    }

    /** 出当期账单，可选当场扣款成功，返回该账单。 */
    private InvoiceDetail paidPeriodInvoice(String subscriptionId) {
        return paidPeriodInvoice(subscriptionId, true);
    }

    private InvoiceDetail paidPeriodInvoice(String subscriptionId, boolean charge) {
        service.issueInvoice(subscriptionId, new IssueInvoiceCommand(MID), null);
        InvoiceDetail invoice = service.listInvoices(subscriptionId, 10).get(0);
        if (!charge) {
            return invoice;
        }
        paymentMethods.bind(subscriptionId, new BindCommand("fake", "tok_visa", "visa", "4242", 12, 2030));
        chargeJob.runAt(MID);
        return service.listInvoices(subscriptionId, 10).get(0);
    }

    private Map<String, Object> onlyRefund(String paymentOrderId) {
        List<Map<String, Object>> rows = jdbc.sql(
                        "SELECT amount_minor, status, idempotency_key FROM refund_order WHERE payment_order_id = ?")
                .param(paymentOrderId)
                .query()
                .listOfRows();
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    private List<Map<String, Object>> listRefundsBySubscription(String subscriptionId) {
        return jdbc.sql(
                        """
                        SELECT r.id
                          FROM refund_order r
                          JOIN payment_order p ON p.id = r.payment_order_id
                          JOIN invoice i ON i.payment_order_id = p.id
                         WHERE i.subscription_id = ?
                        """)
                .param(subscriptionId)
                .query()
                .listOfRows();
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
