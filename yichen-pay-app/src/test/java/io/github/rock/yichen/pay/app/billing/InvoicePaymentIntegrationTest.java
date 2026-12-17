package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.PaymentApplicationService.PaymentDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.InvoiceDetail;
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
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.dev-endpoints-enabled=true"
        })
@Testcontainers
class InvoicePaymentIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final Instant PERIOD_START = BASE.minus(10, ChronoUnit.DAYS);
    private static final Instant PERIOD_END = BASE.plus(20, ChronoUnit.DAYS);
    private static final Instant TRIAL_END = BASE.plus(5, ChronoUnit.DAYS);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private TestRestTemplate rest;

    @Test
    @DisplayName("账单收款创建支付单，重复调用返回同一张在途单")
    void createsOnePaymentPerInvoice() {
        String invoiceId = openInvoice(19900);

        String first = createPayment(invoiceId);
        String second = createPayment(invoiceId);

        assertEquals(first, second);
        PaymentDetail payment = rest.getForObject("/api/payments/" + first, PaymentDetail.class);
        assertEquals("PAYING", payment.status());
        assertEquals(19900, payment.amountMinor());
        assertEquals("CNY", payment.currency());
    }

    @Test
    @DisplayName("支付成功后账单回写为已支付，且不可重复收款")
    void marksInvoicePaidAfterPaymentSucceeds() {
        String invoiceId = openInvoice(5000);
        String paymentId = createPayment(invoiceId);

        ResponseEntity<Void> paid = rest.postForEntity("/api/dev/payments/" + paymentId + "/pay", null, Void.class);
        assertTrue(paid.getStatusCode().is2xxSuccessful());

        InvoiceDetail invoice = rest.getForObject("/api/invoices/" + invoiceId, InvoiceDetail.class);
        assertEquals("PAID", invoice.status());
        assertEquals(paymentId, invoice.paymentOrderId());
        assertNotNull(invoice.paidAt());

        // 已支付账单不再可收款
        ResponseEntity<Map> rejected = rest.postForEntity("/api/invoices/" + invoiceId + "/payments", null, Map.class);
        assertEquals(409, rejected.getStatusCode().value());
    }

    @Test
    @DisplayName("未知账单收款返回 404")
    void rejectsUnknownInvoice() {
        ResponseEntity<Map> response = rest.postForEntity("/api/invoices/INV-NONE/payments", null, Map.class);
        assertEquals(404, response.getStatusCode().value());
    }

    private String openInvoice(long amountMinor) {
        ResponseEntity<IdResponse> subscription = rest.postForEntity(
                "/api/subscriptions",
                new CreateSubscriptionRequest(
                        "C-" + UUID.randomUUID(), "PRO", amountMinor, "CNY", PERIOD_START, PERIOD_END, TRIAL_END),
                IdResponse.class);
        assertTrue(subscription.getStatusCode().is2xxSuccessful());

        ResponseEntity<IdResponse> invoice = rest.postForEntity(
                "/api/subscriptions/" + subscription.getBody().id() + "/invoices",
                new IssueInvoiceRequest(null),
                IdResponse.class);
        assertEquals(201, invoice.getStatusCode().value());
        return invoice.getBody().id();
    }

    private String createPayment(String invoiceId) {
        ResponseEntity<IdResponse> response =
                rest.postForEntity("/api/invoices/" + invoiceId + "/payments", null, IdResponse.class);
        assertEquals(201, response.getStatusCode().value());
        assertTrue(response.getBody().id().startsWith("PO-"));
        return response.getBody().id();
    }

    record CreateSubscriptionRequest(
            String customerId,
            String planCode,
            long amountMinor,
            String currency,
            Instant periodStart,
            Instant periodEnd,
            Instant trialEnd) {}

    record IssueInvoiceRequest(Instant dueAt) {}

    record IdResponse(String id) {}
}
