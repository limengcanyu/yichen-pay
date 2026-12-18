package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.IssueInvoiceCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionChargeJob;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * 控制台订阅与账单详情（ADR 0045）：只读聚合、脱敏支付方式、尝试链与租户切片。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.console.admin.username=admin",
            "yichen.console.admin.password=admin-pass"
        })
@Testcontainers
class ConsoleBillingDetailIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final Instant PERIOD_START = BASE.minus(10, ChronoUnit.DAYS);
    private static final Instant PERIOD_END = BASE.plus(20, ChronoUnit.DAYS);
    private static final Instant TRIAL_END = BASE.plus(5, ChronoUnit.DAYS);
    private static final Instant DUE_AT = BASE.minus(2, ChronoUnit.DAYS);
    private static final String MERCHANT_ID = "MRC-DETAIL";
    private static final String MERCHANT_USER = "detailUser";
    private static final String PASSWORD = "pass-123";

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
    private SubscriptionChargeJob chargeJob;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("订阅详情返回脱敏支付方式、账单统计与最近账单和扣款尝试")
    @SuppressWarnings("unchecked")
    void returnsSubscriptionDetailWithMaskedPaymentMethod() {
        String subscriptionId = newSubscription(null);
        bindPaymentMethod(subscriptionId, "fail_card");
        String invoiceId = issueInvoice(subscriptionId);
        chargeJob.runAt(BASE);
        Session admin = login("admin", "admin-pass");

        Map<String, Object> detail =
                getJson("/api/console/billing/subscriptions/" + subscriptionId, admin.cookieHeader());

        assertEquals(subscriptionId, detail.get("id"));
        assertEquals("PRO", detail.get("planCode"));
        assertEquals("TRIALING", detail.get("status"));

        Map<String, Object> paymentMethod = (Map<String, Object>) detail.get("paymentMethod");
        assertNotNull(paymentMethod);
        assertEquals("fake", paymentMethod.get("provider"));
        assertEquals("4242", paymentMethod.get("last4"));
        assertEquals("ACTIVE", paymentMethod.get("status"));
        assertFalse(paymentMethod.containsKey("token"), "支付方式详情不得返回渠道 token");

        Map<String, Object> stats = (Map<String, Object>) detail.get("stats");
        assertEquals(1, ((Number) stats.get("total")).intValue());
        assertEquals(1, ((Number) stats.get("open")).intValue());
        assertEquals(0, ((Number) stats.get("paid")).intValue());
        assertEquals(1, ((Number) stats.get("failedAttempts")).intValue());

        List<Map<String, Object>> invoices = (List<Map<String, Object>>) detail.get("recentInvoices");
        assertEquals(1, invoices.size());
        assertEquals(invoiceId, invoices.get(0).get("id"));
        assertEquals(subscriptionId, invoices.get(0).get("subscriptionId"));

        List<Map<String, Object>> attempts = (List<Map<String, Object>>) detail.get("recentChargeAttempts");
        assertEquals(1, attempts.size());
        assertEquals(1, ((Number) attempts.get(0).get("attemptNo")).intValue());
        assertEquals("FAILED", attempts.get(0).get("status"));
        assertEquals(invoiceId, attempts.get(0).get("invoiceId"));
    }

    @Test
    @DisplayName("账单详情返回完整扣款尝试链、尝试序号与来源订阅摘要")
    @SuppressWarnings("unchecked")
    void returnsInvoiceDetailWithAttemptChain() {
        String subscriptionId = newSubscription(null);
        bindPaymentMethod(subscriptionId, "fail_card");
        String invoiceId = issueInvoice(subscriptionId);
        chargeJob.runAt(BASE);
        Session admin = login("admin", "admin-pass");
        String firstAttemptId = latestAttemptId(invoiceId);

        ResponseEntity<String> retried =
                post("/api/console/billing/charge-attempts/" + firstAttemptId + "/retry", admin);
        assertEquals(200, retried.getStatusCode().value());

        Map<String, Object> detail = getJson("/api/console/billing/invoices/" + invoiceId, admin.cookieHeader());

        assertEquals(invoiceId, detail.get("id"));
        assertEquals(subscriptionId, detail.get("subscriptionId"));
        assertEquals("OPEN", detail.get("status"));
        assertEquals(19900, ((Number) detail.get("amountMinor")).longValue());
        assertNotNull(detail.get("dueAt"));

        Map<String, Object> brief = (Map<String, Object>) detail.get("subscription");
        assertEquals(subscriptionId, brief.get("id"));
        assertEquals("PRO", brief.get("planCode"));
        assertEquals("TRIALING", brief.get("status"));

        List<Map<String, Object>> attempts = (List<Map<String, Object>>) detail.get("chargeAttempts");
        assertEquals(2, attempts.size());
        assertEquals(1, ((Number) attempts.get(0).get("attemptNo")).intValue());
        assertEquals(2, ((Number) attempts.get(1).get("attemptNo")).intValue());
        assertEquals(firstAttemptId, attempts.get(0).get("paymentOrderId"));
        assertEquals("FAILED", attempts.get(1).get("status"));
        assertNotNull(attempts.get(1).get("failureReason"));
    }

    @Test
    @DisplayName("商户用户能读本商户订阅与账单详情，越权与不存在一律 404")
    void merchantUserReadsOnlyOwnDetails() {
        seedMerchantUser();
        String ownSubscriptionId = newSubscription(MERCHANT_ID);
        String ownInvoiceId = issueInvoice(ownSubscriptionId);
        String otherSubscriptionId = newSubscription(null);
        String otherInvoiceId = issueInvoice(otherSubscriptionId);
        Session merchant = login(MERCHANT_USER, PASSWORD);
        assertEquals(200, merchant.status());

        assertEquals(
                200,
                get("/api/console/billing/subscriptions/" + ownSubscriptionId, merchant.cookieHeader())
                        .getStatusCode()
                        .value());
        assertEquals(
                200,
                get("/api/console/billing/invoices/" + ownInvoiceId, merchant.cookieHeader())
                        .getStatusCode()
                        .value());

        assertEquals(
                404,
                get("/api/console/billing/subscriptions/" + otherSubscriptionId, merchant.cookieHeader())
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                get("/api/console/billing/invoices/" + otherInvoiceId, merchant.cookieHeader())
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                get("/api/console/billing/subscriptions/SUB-NOT-EXISTS", merchant.cookieHeader())
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                get("/api/console/billing/invoices/INV-NOT-EXISTS", merchant.cookieHeader())
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("未登录读取详情返回 401")
    void rejectsAnonymousDetailRead() {
        String subscriptionId = newSubscription(null);

        assertEquals(
                401,
                get("/api/console/billing/subscriptions/" + subscriptionId, null)
                        .getStatusCode()
                        .value());
        assertEquals(
                401,
                get("/api/console/billing/invoices/INV-ANY", null)
                        .getStatusCode()
                        .value());
    }

    private String newSubscription(String merchantId) {
        return subscriptions.createSubscription(new CreateSubscriptionCommand(
                "C-" + UUID.randomUUID(), "PRO", 19900, "CNY", PERIOD_START, PERIOD_END, TRIAL_END, merchantId));
    }

    private String issueInvoice(String subscriptionId) {
        return subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(DUE_AT));
    }

    private void bindPaymentMethod(String subscriptionId, String token) {
        Map<String, Object> body = Map.of("provider", "fake", "token", token, "brand", "visa", "last4", "4242");
        ResponseEntity<Map> response =
                rest.postForEntity("/api/subscriptions/" + subscriptionId + "/payment-methods", body, Map.class);
        assertEquals(201, response.getStatusCode().value());
    }

    private String latestAttemptId(String invoiceId) {
        return jdbc.sql(
                        "SELECT id FROM payment_order WHERE invoice_id = :invoiceId ORDER BY created_at DESC, id DESC LIMIT 1")
                .param("invoiceId", invoiceId)
                .query(String.class)
                .single();
    }

    private void seedMerchantUser() {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", MERCHANT_ID)
                .param("code", "detail")
                .param("name", "详情商户")
                .update();
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-DETAIL")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getJson(String path, String cookie) {
        ResponseEntity<Map> response =
                rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value());
        return response.getBody();
    }

    private ResponseEntity<String> get(String path, String cookie) {
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(cookie)), String.class);
    }

    private ResponseEntity<String> post(String path, Session session) {
        HttpHeaders headers = headers(session.cookieHeader());
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>("{}", headers), String.class);
    }

    private static HttpHeaders headers(String cookie) {
        HttpHeaders headers = new HttpHeaders();
        if (cookie != null && !cookie.isBlank()) {
            headers.add(HttpHeaders.COOKIE, cookie);
        }
        return headers;
    }

    private Session login(String username, String password) {
        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        String token = jsonField(csrf.getBody(), "token");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        headers.add("X-XSRF-TOKEN", token);

        ResponseEntity<String> response = rest.postForEntity(
                "/api/console/auth/login",
                new HttpEntity<>("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}", headers),
                String.class);
        collectCookies(response, cookies);
        return new Session(
                response.getStatusCode().value(),
                response.getBody(),
                cookieHeader(cookies),
                cookies.getOrDefault("XSRF-TOKEN", token));
    }

    private static void collectCookies(ResponseEntity<?> response, Map<String, String> cookies) {
        List<String> setCookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        if (setCookies == null) {
            return;
        }
        for (String setCookie : setCookies) {
            String pair = setCookie.split(";", 2)[0];
            int idx = pair.indexOf('=');
            if (idx > 0) {
                cookies.put(pair.substring(0, idx), pair.substring(idx + 1));
            }
        }
    }

    private static String cookieHeader(Map<String, String> cookies) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : cookies.entrySet()) {
            if (!sb.isEmpty()) {
                sb.append("; ");
            }
            sb.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return sb.toString();
    }

    private static String jsonField(String body, String field) {
        if (body == null) {
            return null;
        }
        String needle = "\"" + field + "\":";
        int idx = body.indexOf(needle);
        if (idx < 0) {
            return null;
        }
        int start = idx + needle.length();
        char first = body.charAt(start);
        if (first == '"') {
            int end = body.indexOf('"', start + 1);
            return body.substring(start + 1, end);
        }
        int end = start;
        while (end < body.length() && ",}".indexOf(body.charAt(end)) < 0) {
            end++;
        }
        return body.substring(start, end).trim();
    }

    private record Session(int status, String body, String cookieHeader, String csrfToken) {}
}
