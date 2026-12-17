package io.github.rock.yichen.pay.app.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.InvoiceDetail;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.SubscriptionDetail;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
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
class SubscriptionBillingIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    /**
     * 服务使用真实时钟，账期与试用结束必须相对当前时间，试用结束晚于创建时间。
     * 截断到秒：PostgreSQL 只存微秒，纳秒精度经数据库往返后会被截断。
     */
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
    @DisplayName("创建订阅后为试用中，可按订阅号与客户查询")
    void createsTrialingSubscription() {
        String customerId = unique("C");
        String id = createSubscription(customerId, 9900);

        ResponseEntity<SubscriptionDetail> detail =
                rest.getForEntity("/api/subscriptions/" + id, SubscriptionDetail.class);

        assertEquals(200, detail.getStatusCode().value());
        assertEquals("TRIALING", detail.getBody().status());
        assertEquals(9900, detail.getBody().amountMinor());
        assertEquals("CNY", detail.getBody().currency());
        assertEquals(TRIAL_END, detail.getBody().trialEnd());

        List<?> list = rest.getForObject("/api/subscriptions?customerId=" + customerId, List.class);
        assertEquals(1, list.size());
    }

    @Test
    @DisplayName("试用中取消立即生效，激活后取消登记为到期取消")
    void cancelRespectsSubscriptionStatus() {
        String trialingId = createSubscription(unique("C"), 1000);
        ResponseEntity<Void> canceled =
                rest.postForEntity("/api/subscriptions/" + trialingId + "/cancel", null, Void.class);
        assertEquals(HttpStatus.NO_CONTENT, canceled.getStatusCode());
        assertEquals(
                "CANCELED",
                rest.getForObject("/api/subscriptions/" + trialingId, SubscriptionDetail.class)
                        .status());

        String activeId = createSubscription(unique("C"), 1000);
        rest.postForEntity("/api/subscriptions/" + activeId + "/activate", null, Void.class);
        rest.postForEntity("/api/subscriptions/" + activeId + "/cancel", null, Void.class);

        SubscriptionDetail active = rest.getForObject("/api/subscriptions/" + activeId, SubscriptionDetail.class);
        assertEquals("ACTIVE", active.status());
        assertTrue(active.cancelAtPeriodEnd());
    }

    @Test
    @DisplayName("按当前账期出账，重复出账返回同一张账单")
    void issueInvoiceIsIdempotentPerPeriod() {
        String subscriptionId = createSubscription(unique("C"), 19900);

        String first = issueInvoice(subscriptionId, null);
        String second = issueInvoice(subscriptionId, null);

        assertEquals(first, second);
        InvoiceDetail invoice = rest.getForObject("/api/invoices/" + first, InvoiceDetail.class);
        assertEquals("OPEN", invoice.status());
        assertEquals(19900, invoice.amountMinor());
        assertEquals(PERIOD_START, invoice.periodStart());
        assertEquals(PERIOD_END, invoice.periodEnd());
        assertEquals(PERIOD_END.plus(7, ChronoUnit.DAYS), invoice.dueAt());
        assertNotNull(invoice.issuedAt());

        List<?> invoices = rest.getForObject("/api/subscriptions/" + subscriptionId + "/invoices", List.class);
        assertEquals(1, invoices.size());
    }

    @Test
    @DisplayName("出账可指定到期时间")
    void issueInvoiceAcceptsExplicitDueAt() {
        String subscriptionId = createSubscription(unique("C"), 5000);
        Instant dueAt = PERIOD_END.plus(1, ChronoUnit.DAYS);

        String invoiceId = issueInvoice(subscriptionId, dueAt);

        assertEquals(
                dueAt,
                rest.getForObject("/api/invoices/" + invoiceId, InvoiceDetail.class)
                        .dueAt());
    }

    @Test
    @DisplayName("金额为 0 返回 400，未知订阅与账单返回 404")
    void rejectsInvalidRequests() {
        ResponseEntity<Map> badAmount = rest.postForEntity(
                "/api/subscriptions", new CreateSubscriptionRequest(unique("C"), "PRO", 0, "CNY"), Map.class);
        assertEquals(400, badAmount.getStatusCode().value());

        assertEquals(
                404,
                rest.getForEntity("/api/subscriptions/SUB-NONE", Map.class)
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                rest.getForEntity("/api/invoices/INV-NONE", Map.class)
                        .getStatusCode()
                        .value());
    }

    private String createSubscription(String customerId, long amountMinor) {
        ResponseEntity<IdResponse> response = rest.postForEntity(
                "/api/subscriptions",
                new CreateSubscriptionRequest(
                        customerId, "PRO", amountMinor, "CNY", PERIOD_START, PERIOD_END, TRIAL_END),
                IdResponse.class);
        assertEquals(201, response.getStatusCode().value());
        assertTrue(response.getBody().id().startsWith("SUB-"));
        return response.getBody().id();
    }

    private String issueInvoice(String subscriptionId, Instant dueAt) {
        ResponseEntity<IdResponse> response = rest.postForEntity(
                "/api/subscriptions/" + subscriptionId + "/invoices", new IssueInvoiceRequest(dueAt), IdResponse.class);
        assertEquals(201, response.getStatusCode().value());
        assertTrue(response.getBody().id().startsWith("INV-"));
        return response.getBody().id();
    }

    private String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    record CreateSubscriptionRequest(
            String customerId,
            String planCode,
            long amountMinor,
            String currency,
            Instant periodStart,
            Instant periodEnd,
            Instant trialEnd) {

        CreateSubscriptionRequest(String customerId, String planCode, long amountMinor, String currency) {
            this(customerId, planCode, amountMinor, currency, PERIOD_START, PERIOD_END, TRIAL_END);
        }
    }

    record IssueInvoiceRequest(Instant dueAt) {}

    record IdResponse(String id) {}
}
