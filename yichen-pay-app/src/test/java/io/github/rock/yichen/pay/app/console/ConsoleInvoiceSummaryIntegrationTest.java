package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.billing.PlanApplicationService;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreatePlanCommand;
import io.github.rock.yichen.pay.app.billing.PlanApplicationService.CreateSubscriptionFromPlanCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.ChangePlanCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.IssueInvoiceCommand;
import io.github.rock.yichen.pay.core.billing.BillingPeriod;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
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
 * 账单金额概览（ADR 0056）：一次聚合按状态与类型分桶，商户切片，未登录 401。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.console.admin.username=admin",
            "yichen.console.admin.password=admin-pass"
        })
@Testcontainers
@AutoConfigureTestRestTemplate
class ConsoleInvoiceSummaryIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant START = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant MID = START.plusSeconds(15 * 24 * 3600);
    private static final BillingPeriod MONTH_30_DAYS = BillingPeriod.days(30);
    private static final String MERCHANT_A = "MRC-SUM-A";
    private static final String MERCHANT_B = "MRC-SUM-B";
    private static final String PASSWORD = "pass-123";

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
    private SubscriptionApplicationService subscriptions;

    @Autowired
    private PlanApplicationService plans;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("按订阅聚合：总计与按状态、按类型分桶都对得上")
    void summarizesByStatusAndKind() {
        String subscriptionId = subscriptionWithProration(MERCHANT_A, 9_900L);
        markPeriodPaid(subscriptionId);

        ResponseEntity<String> response =
                get("/api/console/billing/invoices/summary?subscriptionId=" + subscriptionId, loginAdmin());
        assertEquals(200, response.getStatusCode().value());
        String body = response.getBody();

        assertTrue(body.contains("\"totalCount\":2"), body);
        assertTrue(body.contains("\"totalAmountMinor\":14900"), body);
        assertTrue(body.contains("{\"key\":\"PAID\",\"count\":1,\"amountMinor\":9900}"), body);
        assertTrue(body.contains("{\"key\":\"OPEN\",\"count\":1,\"amountMinor\":5000}"), body);
        assertTrue(body.contains("{\"key\":\"PERIOD\",\"count\":1,\"amountMinor\":9900}"), body);
        assertTrue(body.contains("{\"key\":\"PRORATION\",\"count\":1,\"amountMinor\":5000}"), body);
    }

    @Test
    @DisplayName("按类型过滤只统计补差账单，非法类型 400")
    void filtersByKind() {
        String subscriptionId = subscriptionWithProration(MERCHANT_A, 9_900L);
        markPeriodPaid(subscriptionId);
        Session admin = loginAdmin();

        ResponseEntity<String> proration = get(
                "/api/console/billing/invoices/summary?subscriptionId=" + subscriptionId + "&kind=PRORATION", admin);
        assertEquals(200, proration.getStatusCode().value());
        assertTrue(proration.getBody().contains("\"totalCount\":1"), proration.getBody());
        assertTrue(proration.getBody().contains("\"totalAmountMinor\":5000"), proration.getBody());
        assertFalse(proration.getBody().contains("\"key\":\"PERIOD\""), proration.getBody());

        ResponseEntity<String> invalid = get("/api/console/billing/invoices/summary?kind=BOGUS", admin);
        assertEquals(400, invalid.getStatusCode().value());
    }

    @Test
    @DisplayName("商户用户只统计本商户，传别家 merchantId 也不越权")
    void scopesToMerchant() {
        seedMerchant(MERCHANT_A);
        seedMerchant(MERCHANT_B);
        String ownSubscription = subscriptionWithProration(MERCHANT_A, 12_345L);
        subscriptionWithProration(MERCHANT_B, 54_321L);

        long expectedOwn = jdbc.sql(
                        """
                        SELECT COALESCE(SUM(i.amount_minor), 0)
                        FROM invoice i JOIN subscription s ON s.id = i.subscription_id
                        WHERE s.merchant_id = :merchantId
                        """)
                .param("merchantId", MERCHANT_A)
                .query(Long.class)
                .single();
        long expectedOther = jdbc.sql(
                        """
                        SELECT COALESCE(SUM(i.amount_minor), 0)
                        FROM invoice i JOIN subscription s ON s.id = i.subscription_id
                        WHERE s.merchant_id = :merchantId
                        """)
                .param("merchantId", MERCHANT_B)
                .query(Long.class)
                .single();
        assertTrue(expectedOwn > 0 && expectedOther > 0);

        Session merchant = login(seedUser(MERCHANT_A, "sum-user"), PASSWORD);

        ResponseEntity<String> scoped = get("/api/console/billing/invoices/summary", merchant);
        assertEquals(200, scoped.getStatusCode().value());
        assertTrue(scoped.getBody().contains("\"totalAmountMinor\":" + expectedOwn), scoped.getBody());

        ResponseEntity<String> crossed =
                get("/api/console/billing/invoices/summary?merchantId=" + MERCHANT_B, merchant);
        assertEquals(200, crossed.getStatusCode().value());
        assertTrue(crossed.getBody().contains("\"totalAmountMinor\":" + expectedOwn), crossed.getBody());
        assertFalse(crossed.getBody().contains("\"totalAmountMinor\":" + expectedOther), crossed.getBody());

        ResponseEntity<String> adminView =
                get("/api/console/billing/invoices/summary?merchantId=" + MERCHANT_B, loginAdmin());
        assertTrue(adminView.getBody().contains("\"totalAmountMinor\":" + expectedOther), adminView.getBody());

        // 明细能按订阅查到，概览也认这个订阅号
        ResponseEntity<String> bySubscription =
                get("/api/console/billing/invoices/summary?subscriptionId=" + ownSubscription, merchant);
        assertEquals(200, bySubscription.getStatusCode().value());
    }

    @Test
    @DisplayName("未登录访问概览 401")
    void requiresLogin() {
        ResponseEntity<String> anonymous = rest.getForEntity("/api/console/billing/invoices/summary", String.class);
        assertEquals(401, anonymous.getStatusCode().value());
    }

    /** 出正账单后升级，凑出「正账单 + 补差账单」两张；补差按剩余时间折算为金额差的一半。 */
    private String subscriptionWithProration(String merchantId, long amountMinor) {
        seedMerchant(merchantId);
        String pro = plans.createPlan(
                new CreatePlanCommand(unique("PRO"), "PRO", amountMinor, "CNY", MONTH_30_DAYS, 14), merchantId);
        String team = plans.createPlan(
                new CreatePlanCommand(unique("TEAM"), "TEAM", amountMinor + 10_000, "CNY", MONTH_30_DAYS, 14),
                merchantId);
        String proCode = plans.queryPlan(pro, merchantId).code();
        String subscriptionId = plans.createSubscriptionFromPlan(
                new CreateSubscriptionFromPlanCommand(unique("C"), proCode, START), merchantId, merchantId);
        subscriptions.activateSubscription(subscriptionId);
        subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(MID), null);
        subscriptions.changePlan(subscriptionId, new ChangePlanCommand(team));
        return subscriptionId;
    }

    /** 概览不区分是否收款，这里只把正账单置 PAID 凑出状态分桶，不走真实支付链路。 */
    private void markPeriodPaid(String subscriptionId) {
        jdbc.sql(
                        """
                        UPDATE invoice SET status = 'PAID', paid_at = :paidAt
                        WHERE subscription_id = :id AND invoice_kind = 'PERIOD'
                        """)
                .param("paidAt", java.sql.Timestamp.from(MID))
                .param("id", subscriptionId)
                .update();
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
                .param("name", "概览商户 " + id)
                .update();
    }

    private String seedUser(String merchantId, String username) {
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-" + UUID.randomUUID())
                .param("merchantId", merchantId)
                .param("username", username)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
        return username;
    }

    private Session loginAdmin() {
        return login("admin", "admin-pass");
    }

    private ResponseEntity<String> get(String path, Session session) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(null, headers), String.class);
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
        return new Session(cookieHeader(cookies), cookies.getOrDefault("XSRF-TOKEN", token));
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
        String needle = "\"" + field + "\":\"";
        int idx = body.indexOf(needle);
        if (idx < 0) {
            return null;
        }
        int start = idx + needle.length();
        return body.substring(start, body.indexOf('"', start));
    }

    private record Session(String cookieHeader, String csrfToken) {}

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }
}
