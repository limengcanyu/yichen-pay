package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.InvoiceDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.IssueInvoiceCommand;
import io.github.rock.yichen.pay.core.port.SubscriptionRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 订阅的商户归属（ADR 0037）：订阅记住创建方商户，扣款单与账单沿订阅继承，不再统一记到默认商户。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"yichen.webhook.enabled=false", "yichen.refund.recovery-initial-delay-ms=3600000"})
@Testcontainers
class SubscriptionMerchantOwnershipIntegrationTest {

    private static final String MERCHANT = "MRC-B";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final Instant PERIOD_START = BASE.minus(10, ChronoUnit.DAYS);
    private static final Instant PERIOD_END = BASE.plus(20, ChronoUnit.DAYS);
    private static final Instant TRIAL_END = BASE.plus(5, ChronoUnit.DAYS);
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
    private SubscriptionApplicationService subscriptions;

    @Autowired
    private SubscriptionRepository subscriptionRepository;

    @Autowired
    private SubscriptionChargeJob chargeJob;

    @Autowired
    private PaymentApplicationService payments;

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void ensureMerchant() {
        boolean exists = jdbc.sql("SELECT COUNT(*) FROM merchant WHERE id = :id")
                        .param("id", MERCHANT)
                        .query(Long.class)
                        .single()
                > 0;
        if (!exists) {
            jdbc.sql(
                            """
                            INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                            VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                            """)
                    .param("id", MERCHANT)
                    .param("code", MERCHANT)
                    .param("name", "测试商户 B")
                    .update();
        }
    }

    @Test
    @DisplayName("创建订阅时记录商户，扣款单与账单沿订阅继承该商户")
    void chargeInheritsSubscriptionMerchant() {
        String subscriptionId = newSubscription(MERCHANT);
        String invoiceId = issueDueInvoice(subscriptionId);
        bind(subscriptionId, "tok_visa");

        assertEquals(
                MERCHANT, subscriptionRepository.findMerchantId(subscriptionId).orElseThrow());

        chargeJob.runAt(BASE);

        InvoiceDetail invoice = subscriptions.queryInvoice(invoiceId);
        assertEquals("PAID", invoice.status());
        PaymentApplicationService.PaymentDetail payment = payments.queryPayment(invoice.paymentOrderId());
        assertEquals("SUCCEEDED", payment.status());
        assertEquals(MERCHANT, paymentOrderMerchant(invoice.paymentOrderId()), "扣款单应归属订阅的商户");
    }

    @Test
    @DisplayName("调用方不带商户时订阅归属默认商户，历史行为不变")
    void defaultsToPlatformMerchant() {
        String subscriptionId = newSubscription(null);

        assertEquals(
                "MRC-DEFAULT",
                subscriptionRepository.findMerchantId(subscriptionId).orElseThrow());
    }

    @Test
    @DisplayName("商户名下的账单扣款后，只出现在该商户的账务维度里")
    void invoiceBelongsToMerchantOnly() {
        String subscriptionId = newSubscription(MERCHANT);
        String invoiceId = issueDueInvoice(subscriptionId);
        bind(subscriptionId, "tok_visa");

        chargeJob.runAt(BASE);

        assertEquals(MERCHANT, paymentOrderMerchant(paymentOrderId(invoiceId)));
        assertEquals(0, countPaymentOrders("MRC-DEFAULT", invoiceId), "不应出现在默认商户名下");
        assertNotNull(invoiceId);
    }

    private String newSubscription(String merchantId) {
        return subscriptions.createSubscription(new CreateSubscriptionCommand(
                "C-" + UUID.randomUUID(), "PRO", 19900, "CNY", PERIOD_START, PERIOD_END, TRIAL_END, merchantId));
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

    private String paymentOrderId(String invoiceId) {
        return jdbc.sql("SELECT id FROM payment_order WHERE invoice_id = :invoiceId ORDER BY created_at DESC LIMIT 1")
                .param("invoiceId", invoiceId)
                .query(String.class)
                .single();
    }

    private String paymentOrderMerchant(String paymentOrderId) {
        return jdbc.sql("SELECT merchant_id FROM payment_order WHERE id = :id")
                .param("id", paymentOrderId)
                .query(String.class)
                .single();
    }

    private long countPaymentOrders(String merchantId, String invoiceId) {
        return jdbc.sql(
                        "SELECT COUNT(*) FROM payment_order WHERE merchant_id = :merchantId AND invoice_id = :invoiceId")
                .param("merchantId", merchantId)
                .param("invoiceId", invoiceId)
                .query(Long.class)
                .single();
    }
}
