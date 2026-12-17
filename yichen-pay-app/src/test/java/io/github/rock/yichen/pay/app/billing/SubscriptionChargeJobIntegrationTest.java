package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.InvoiceDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.IssueInvoiceCommand;
import io.github.rock.yichen.pay.core.billing.Subscription;
import io.github.rock.yichen.pay.core.port.PaymentOrderRepository;
import io.github.rock.yichen.pay.core.port.SubscriptionRepository;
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

@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"yichen.webhook.enabled=false", "yichen.refund.recovery-initial-delay-ms=3600000"})
@Testcontainers
class SubscriptionChargeJobIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final Instant PERIOD_START = BASE.minus(10, ChronoUnit.DAYS);
    private static final Instant PERIOD_END = BASE.plus(20, ChronoUnit.DAYS);
    private static final Instant TRIAL_END = BASE.plus(5, ChronoUnit.DAYS);
    /** 已过期 2 天的账单，进入扣款范围。 */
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
    private SubscriptionRepository subscriptionRepository;

    @Autowired
    private PaymentOrderRepository paymentOrders;

    @Autowired
    private PaymentApplicationService payments;

    @Autowired
    private InvoicePaymentService invoicePayments;

    @Test
    @DisplayName("到期账单用有效支付方式扣款成功，账单转已支付且试用订阅转正")
    void chargesDueInvoiceAndActivatesSubscription() {
        String subscriptionId = newSubscription();
        String invoiceId = issueDueInvoice(subscriptionId);
        bind(subscriptionId, "tok_visa");

        job.runAt(BASE);

        InvoiceDetail invoice = subscriptions.queryInvoice(invoiceId);
        assertEquals("PAID", invoice.status());
        assertNotNull(invoice.paymentOrderId());
        assertTrue(invoice.paymentOrderId().startsWith("PO-"));
        assertEquals("ACTIVE", subscriptions.querySubscription(subscriptionId).status());

        PaymentApplicationService.PaymentDetail payment = payments.queryPayment(invoice.paymentOrderId());
        assertEquals("SUCCEEDED", payment.status());
        assertEquals("fake", payment.provider());
        assertEquals(invoice.amountMinor(), payment.amountMinor());
    }

    @Test
    @DisplayName("渠道拒付按阶梯重试，同一时刻不重复扣，阶梯耗尽后订阅转逾期")
    void retriesOnLadderAndMarksPastDue() {
        String subscriptionId = newSubscription();
        subscriptions.activateSubscription(subscriptionId);
        String invoiceId = issueDueInvoice(subscriptionId);
        bind(subscriptionId, "fail_card");

        job.runAt(BASE);
        assertEquals(1, failedAttempts(invoiceId));

        // 同一时刻重复调度：间隔未到，不产生新尝试
        job.runAt(BASE);
        assertEquals(1, failedAttempts(invoiceId));

        // 阶梯 1/3/5/7 天：累计 5 次尝试后耗尽
        job.runAt(BASE.plus(1, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS));
        assertEquals(2, failedAttempts(invoiceId));
        job.runAt(BASE.plus(4, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS));
        assertEquals(3, failedAttempts(invoiceId));
        job.runAt(BASE.plus(9, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS));
        assertEquals(4, failedAttempts(invoiceId));
        job.runAt(BASE.plus(16, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS));
        assertEquals(5, failedAttempts(invoiceId));
        assertEquals("ACTIVE", subscriptions.querySubscription(subscriptionId).status());

        job.runAt(BASE.plus(24, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS));
        assertEquals("PAST_DUE", subscriptions.querySubscription(subscriptionId).status());
        // 账单不随扣款失败改变状态，仍待支付
        assertEquals("OPEN", subscriptions.queryInvoice(invoiceId).status());
    }

    @Test
    @DisplayName("订阅没有有效支付方式时跳过，不产生扣款单")
    void skipsWithoutActivePaymentMethod() {
        String subscriptionId = newSubscription();
        String invoiceId = issueDueInvoice(subscriptionId);

        job.runAt(BASE);

        assertEquals("OPEN", subscriptions.queryInvoice(invoiceId).status());
        assertTrue(paymentOrders.findActiveByInvoiceId(invoiceId).isEmpty());
        assertTrue(paymentOrders.chargeFailureStats(invoiceId).isEmpty());
    }

    @Test
    @DisplayName("账单已有在途支付单时不重复扣款")
    void skipsWhenPaymentInFlight() {
        String subscriptionId = newSubscription();
        String invoiceId = issueDueInvoice(subscriptionId);
        bind(subscriptionId, "tok_visa");
        String inFlight = invoicePayments.createPayment(invoiceId);

        job.runAt(BASE);

        assertEquals("OPEN", subscriptions.queryInvoice(invoiceId).status());
        assertEquals(
                inFlight,
                paymentOrders.findActiveByInvoiceId(invoiceId).orElseThrow().id());
        assertTrue(paymentOrders.chargeFailureStats(invoiceId).isEmpty());
    }

    @Test
    @DisplayName("逾期订阅在账单扣款成功后恢复 ACTIVE")
    void reactivatesPastDueSubscription() {
        String subscriptionId = newSubscription();
        subscriptions.activateSubscription(subscriptionId);
        String invoiceId = issueDueInvoice(subscriptionId);
        markPastDue(subscriptionId);
        bind(subscriptionId, "tok_visa");

        job.runAt(BASE);

        assertEquals("PAID", subscriptions.queryInvoice(invoiceId).status());
        assertEquals("ACTIVE", subscriptions.querySubscription(subscriptionId).status());
    }

    private String newSubscription() {
        return subscriptions.createSubscription(new CreateSubscriptionCommand(
                "C-" + UUID.randomUUID(), "PRO", 19900, "CNY", PERIOD_START, PERIOD_END, TRIAL_END));
    }

    private String issueDueInvoice(String subscriptionId) {
        return subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(DUE_AT));
    }

    private void bind(String subscriptionId, String token) {
        Map<String, Object> body = Map.of("provider", "fake", "token", token, "brand", "visa", "last4", "4242");
        ResponseEntity<Map> response =
                rest.postForEntity("/api/subscriptions/" + subscriptionId + "/payment-methods", body, Map.class);
        assertEquals(201, response.getStatusCode().value());
    }

    private int failedAttempts(String invoiceId) {
        return paymentOrders.chargeFailureStats(invoiceId).orElseThrow().failedAttempts();
    }

    private void markPastDue(String subscriptionId) {
        Subscription subscription =
                subscriptionRepository.findById(subscriptionId).orElseThrow();
        subscription.markPastDue(BASE);
        subscriptionRepository.update(subscription);
    }
}
