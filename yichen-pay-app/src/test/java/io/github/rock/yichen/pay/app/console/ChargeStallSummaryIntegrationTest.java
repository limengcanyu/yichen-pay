package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import org.junit.jupiter.api.BeforeEach;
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
 * 扣款停滞概览（ADR 0062）：按待收账单去重后按原因分桶，五个原因固定全量返回；按商户切片。
 * 阶梯只配 1 档，方便在一两轮任务内走完「等待 → 耗尽」。
 * <p>
 * 每个用例只造自己需要的原因：缺卡与暂停对扣款任务是跳过，因此可以和「耗尽」放在同一批里跑多轮；
 * 「等待重试」会随轮次被推成耗尽，单独成例。
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.console.admin.username=admin",
            "yichen.console.admin.password=admin-pass",
            "yichen.billing.charge.retry-delays-days=1"
        })
@Testcontainers
class ChargeStallSummaryIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final Instant PERIOD_START = BASE.minus(10, ChronoUnit.DAYS);
    private static final Instant PERIOD_END = BASE.plus(20, ChronoUnit.DAYS);
    private static final Instant TRIAL_END = BASE.plus(5, ChronoUnit.DAYS);
    private static final Instant DUE_AT = BASE.minus(2, ChronoUnit.DAYS);
    private static final long AMOUNT = 19900;

    private static final String MERCHANT_A = "MRC-STALL-A";
    private static final String MERCHANT_B = "MRC-STALL-B";
    private static final String USER_A = "stallUserA";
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

    /**
     * 概览只统计 {@code OPEN} 账单，而同一个类共享容器与上下文：把上一轮遗留的待收账单置为作废，
     * 扣款任务与概览因此都只看本轮造的数据（直接改库，刻意跳过状态机）。
     */
    @BeforeEach
    void closeLeftoverOpenInvoices() {
        jdbc.sql("UPDATE invoice SET status = 'VOID', void_reason = 'test-reset' WHERE status = 'OPEN'")
                .update();
    }

    @Test
    @DisplayName("缺卡、耗尽与暂停各落一桶：按账单去重计数，金额是账单金额求和")
    @SuppressWarnings("unchecked")
    void bucketsStallReasonsByInvoice() {
        // 缺卡：先扣失败一次，再解绑支付方式（之后扣款任务会跳过，不影响别的场景）
        String missingCard = activeSubscription(null);
        bind(missingCard, "fail_card");
        issueInvoice(missingCard);

        // 耗尽：1 档阶梯，第二次失败后第三轮判定耗尽
        String exhausted = activeSubscription(null);
        bind(exhausted, "fail_card");
        issueInvoice(exhausted);

        // 暂停：暂停优先于阶梯，扣款任务从此跳过
        String paused = activeSubscription(null);
        bind(paused, "fail_card");
        issueInvoice(paused);

        chargeJob.runAt(BASE);
        unbindActivePaymentMethod(missingCard);
        subscriptions.pauseSubscription(paused);

        chargeJob.runAt(BASE.plus(2, ChronoUnit.DAYS));
        chargeJob.runAt(BASE.plus(4, ChronoUnit.DAYS));

        Map<String, Object> summary = summary(login("admin", "admin-pass").cookieHeader());

        assertEquals(3, ((Number) summary.get("stalledInvoices")).intValue());
        assertEquals(3 * AMOUNT, ((Number) summary.get("stalledAmountMinor")).longValue());

        List<Map<String, Object>> buckets = (List<Map<String, Object>>) summary.get("buckets");
        assertEquals(5, buckets.size(), "五个原因固定全量返回，0 也在");
        assertEquals(
                List.of("PAUSED", "IN_FLIGHT", "NO_PAYMENT_METHOD", "EXHAUSTED", "RETRY_WAIT"),
                buckets.stream().map(bucket -> bucket.get("reason")).toList(),
                "桶顺序与枚举声明一致");
        assertEquals(1, count(summary, "NO_PAYMENT_METHOD"));
        assertEquals(1, count(summary, "EXHAUSTED"));
        assertEquals(1, count(summary, "PAUSED"));
        assertEquals(0, count(summary, "RETRY_WAIT"));
        assertEquals(0, count(summary, "IN_FLIGHT"));
        assertEquals(AMOUNT, amount(summary, "EXHAUSTED"));
    }

    @Test
    @DisplayName("失败一次仍在阶梯内：只落等待重试一桶")
    void bucketsRetryWait() {
        String waiting = activeSubscription(null);
        bind(waiting, "fail_card");
        issueInvoice(waiting);

        chargeJob.runAt(BASE);

        Map<String, Object> summary = summary(login("admin", "admin-pass").cookieHeader());
        assertEquals(1, ((Number) summary.get("stalledInvoices")).intValue());
        assertEquals(1, count(summary, "RETRY_WAIT"));
        assertEquals(AMOUNT, amount(summary, "RETRY_WAIT"));
    }

    @Test
    @DisplayName("商户用户只看本商户的停滞分布，管理员看全平台")
    void merchantScopeSlicesStalls() {
        seedMerchant(MERCHANT_A);
        seedMerchant(MERCHANT_B);
        seedMerchantUser(MERCHANT_A, USER_A);

        String ownMerchant = activeSubscription(MERCHANT_A);
        bind(ownMerchant, "fail_card");
        issueInvoice(ownMerchant);

        String otherMerchant = activeSubscription(MERCHANT_B);
        bind(otherMerchant, "fail_card");
        issueInvoice(otherMerchant);

        // 同一轮扣款让两张账单各失败一次，避免后造的账单被前一轮推动
        chargeJob.runAt(BASE);

        Session merchant = login(USER_A, PASSWORD);
        assertEquals(200, merchant.status());
        Map<String, Object> scoped = summary(merchant.cookieHeader());
        assertEquals(1, ((Number) scoped.get("stalledInvoices")).intValue());
        assertEquals(1, count(scoped, "RETRY_WAIT"));

        Map<String, Object> platform = summary(login("admin", "admin-pass").cookieHeader());
        assertEquals(2, ((Number) platform.get("stalledInvoices")).intValue());
        assertEquals(2, count(platform, "RETRY_WAIT"));
    }

    @Test
    @DisplayName("未登录读取停滞概览返回 401")
    void rejectsAnonymousSummaryRead() {
        assertEquals(
                401,
                rest.exchange(
                                "/api/console/billing/charge-attempts/summary",
                                HttpMethod.GET,
                                new HttpEntity<>(new HttpHeaders()),
                                String.class)
                        .getStatusCode()
                        .value());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> summary(String cookie) {
        ResponseEntity<Map> response = rest.exchange(
                "/api/console/billing/charge-attempts/summary",
                HttpMethod.GET,
                new HttpEntity<>(headers(cookie)),
                Map.class);
        assertEquals(200, response.getStatusCode().value());
        Map<String, Object> body = response.getBody();
        assertNotNull(body);
        return body;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> bucket(Map<String, Object> summary, String reason) {
        List<Map<String, Object>> buckets = (List<Map<String, Object>>) summary.get("buckets");
        return buckets.stream()
                .filter(item -> reason.equals(item.get("reason")))
                .findFirst()
                .orElseThrow();
    }

    private static int count(Map<String, Object> summary, String reason) {
        return ((Number) bucket(summary, reason).get("invoices")).intValue();
    }

    private static long amount(Map<String, Object> summary, String reason) {
        return ((Number) bucket(summary, reason).get("amountMinor")).longValue();
    }

    private String activeSubscription(String merchantId) {
        String subscriptionId = subscriptions.createSubscription(new CreateSubscriptionCommand(
                "C-" + UUID.randomUUID(), "PRO", AMOUNT, "CNY", PERIOD_START, PERIOD_END, TRIAL_END, merchantId));
        subscriptions.activateSubscription(subscriptionId);
        return subscriptionId;
    }

    private String issueInvoice(String subscriptionId) {
        return subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(DUE_AT));
    }

    private void bind(String subscriptionId, String token) {
        Map<String, Object> body = Map.of("provider", "fake", "token", token, "brand", "visa", "last4", "4242");
        ResponseEntity<Map> response =
                rest.postForEntity("/api/subscriptions/" + subscriptionId + "/payment-methods", body, Map.class);
        assertEquals(201, response.getStatusCode().value());
    }

    private void unbindActivePaymentMethod(String subscriptionId) {
        String methodId = jdbc.sql(
                        "SELECT id FROM subscription_payment_method WHERE subscription_id = :id AND status = 'ACTIVE'")
                .param("id", subscriptionId)
                .query(String.class)
                .single();
        ResponseEntity<Map> response =
                rest.exchange("/api/payment-methods/" + methodId, HttpMethod.DELETE, null, Map.class);
        assertEquals(204, response.getStatusCode().value());
    }

    private void seedMerchant(String merchantId) {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", merchantId)
                .param("code", merchantId.toLowerCase())
                .param("name", "停滞商户 " + merchantId)
                .update();
    }

    private void seedMerchantUser(String merchantId, String username) {
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-" + username)
                .param("merchantId", merchantId)
                .param("username", username)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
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
        if (body.charAt(start) == '"') {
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
