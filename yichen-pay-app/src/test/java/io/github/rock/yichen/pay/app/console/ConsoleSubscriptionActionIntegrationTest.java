package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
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
 * 控制台订阅写操作（ADR 0041）：取消、结束试用与手动出账，全部复用既有用例方法。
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
class ConsoleSubscriptionActionIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final Instant PERIOD_START = BASE.minus(10, ChronoUnit.DAYS);
    private static final Instant PERIOD_END = BASE.plus(20, ChronoUnit.DAYS);
    private static final Instant TRIAL_END = BASE.plus(5, ChronoUnit.DAYS);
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
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("取消正常订阅只登记到期取消，订阅仍为 ACTIVE 并写审计")
    void cancelsActiveSubscriptionAtPeriodEnd() {
        String subscriptionId = newSubscription("MRC-DEFAULT");
        subscriptions.activateSubscription(subscriptionId);
        Session admin = login("admin", "admin-pass");

        ResponseEntity<String> response =
                post("/api/console/billing/subscriptions/" + subscriptionId + "/cancel", admin);

        assertEquals(200, response.getStatusCode().value());
        assertEquals("ACTIVE", jsonField(response.getBody(), "status"));
        assertEquals("true", jsonField(response.getBody(), "cancelAtPeriodEnd"));
        assertEquals(1, auditCount("SUBSCRIPTION_CANCEL", subscriptionId));
    }

    @Test
    @DisplayName("取消试用中订阅立即转已取消，账单状态不受影响")
    void cancelsTrialingSubscriptionImmediately() {
        String subscriptionId = newSubscription("MRC-DEFAULT");
        Session admin = login("admin", "admin-pass");

        ResponseEntity<String> response =
                post("/api/console/billing/subscriptions/" + subscriptionId + "/cancel", admin);

        assertEquals(200, response.getStatusCode().value());
        assertEquals("CANCELED", jsonField(response.getBody(), "status"));
        assertEquals(1, auditCount("SUBSCRIPTION_CANCEL", subscriptionId));
    }

    @Test
    @DisplayName("结束试用把订阅转正常计费，重复激活返回 400")
    void activatesTrialingSubscription() {
        String subscriptionId = newSubscription("MRC-DEFAULT");
        Session admin = login("admin", "admin-pass");

        ResponseEntity<String> first =
                post("/api/console/billing/subscriptions/" + subscriptionId + "/activate", admin);
        assertEquals(200, first.getStatusCode().value());
        assertEquals("ACTIVE", jsonField(first.getBody(), "status"));
        assertEquals(1, auditCount("SUBSCRIPTION_ACTIVATE", subscriptionId));

        ResponseEntity<String> second =
                post("/api/console/billing/subscriptions/" + subscriptionId + "/activate", admin);
        assertEquals(400, second.getStatusCode().value());
    }

    @Test
    @DisplayName("手动出账按当前账期出账，重复出账返回同一账单")
    void issueInvoiceIsIdempotent() {
        String subscriptionId = newSubscription("MRC-DEFAULT");
        Session admin = login("admin", "admin-pass");

        ResponseEntity<String> first =
                post("/api/console/billing/subscriptions/" + subscriptionId + "/invoices", admin);
        assertEquals(200, first.getStatusCode().value());
        String invoiceId = jsonField(first.getBody(), "id");
        assertNotNull(invoiceId);
        assertEquals("OPEN", jsonField(first.getBody(), "status"));
        assertEquals(19900, jsonLongField(first.getBody(), "amountMinor"));

        ResponseEntity<String> second =
                post("/api/console/billing/subscriptions/" + subscriptionId + "/invoices", admin);
        assertEquals(200, second.getStatusCode().value());
        assertEquals(invoiceId, jsonField(second.getBody(), "id"));

        Integer count = jdbc.sql("SELECT COUNT(*) FROM invoice WHERE subscription_id = :id")
                .param("id", subscriptionId)
                .query(Integer.class)
                .single();
        assertEquals(1, count);
        // 两次点击各记一条审计，幂等接口不区分新建与复用
        assertEquals(2, auditCount("INVOICE_ISSUE", invoiceId));
    }

    @Test
    @DisplayName("商户用户只能操作本商户订阅，越权一律 404")
    void merchantUserActsOnlyOnOwnSubscriptions() {
        String merchantId = "MRC-ACT-" + UUID.randomUUID();
        String username = "actUser" + merchantId.substring(9, 17);
        seedMerchantUser(merchantId, username);

        String ownSubscriptionId = newSubscription(merchantId);
        String otherSubscriptionId = newSubscription("MRC-DEFAULT");
        Session merchant = login(username, PASSWORD);
        assertEquals(200, merchant.status());

        ResponseEntity<String> own =
                post("/api/console/billing/subscriptions/" + ownSubscriptionId + "/activate", merchant);
        assertEquals(200, own.getStatusCode().value());
        assertEquals("ACTIVE", jsonField(own.getBody(), "status"));

        ResponseEntity<String> forbiddenActivate =
                post("/api/console/billing/subscriptions/" + otherSubscriptionId + "/activate", merchant);
        assertEquals(404, forbiddenActivate.getStatusCode().value());
        ResponseEntity<String> forbiddenCancel =
                post("/api/console/billing/subscriptions/" + otherSubscriptionId + "/cancel", merchant);
        assertEquals(404, forbiddenCancel.getStatusCode().value());
        ResponseEntity<String> forbiddenIssue =
                post("/api/console/billing/subscriptions/" + otherSubscriptionId + "/invoices", merchant);
        assertEquals(404, forbiddenIssue.getStatusCode().value());

        // 越权失败不写审计，自己的操作记到本商户名下
        assertEquals(0, auditCount("SUBSCRIPTION_CANCEL", otherSubscriptionId));
        assertEquals(1, auditCountForMerchant("SUBSCRIPTION_ACTIVATE", ownSubscriptionId, merchantId));
    }

    @Test
    @DisplayName("未登录访问写端点返回 401，不带 CSRF 的请求先被 CSRF 拦下")
    void rejectsAnonymousSubscriptionActions() {
        String subscriptionId = newSubscription("MRC-DEFAULT");

        // 没带 CSRF token 的 POST 先撞 CSRF 校验
        assertEquals(
                403,
                rest.exchange(
                                "/api/console/billing/subscriptions/" + subscriptionId + "/cancel",
                                HttpMethod.POST,
                                new HttpEntity<>("{}"),
                                String.class)
                        .getStatusCode()
                        .value());

        // 带合法 CSRF token 但没有登录会话，才轮到认证拦成 401
        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", jsonField(csrf.getBody(), "token"));
        headers.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        assertEquals(
                401,
                rest.exchange(
                                "/api/console/billing/subscriptions/" + subscriptionId + "/invoices",
                                HttpMethod.POST,
                                new HttpEntity<>("{}", headers),
                                String.class)
                        .getStatusCode()
                        .value());
    }

    private String newSubscription(String merchantId) {
        return subscriptions.createSubscription(new CreateSubscriptionCommand(
                "C-" + UUID.randomUUID(), "PRO", 19900, "CNY", PERIOD_START, PERIOD_END, TRIAL_END, merchantId));
    }

    private void seedMerchantUser(String merchantId, String username) {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        """)
                .param("id", merchantId)
                .param("code", "act")
                .param("name", "订阅动作商户")
                .update();
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        """)
                .param("id", "USR-" + merchantId)
                .param("merchantId", merchantId)
                .param("username", username)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    private int auditCount(String action, String targetId) {
        return jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = :action AND target_id = :targetId")
                .param("action", action)
                .param("targetId", targetId)
                .query(Integer.class)
                .single();
    }

    private int auditCountForMerchant(String action, String targetId, String merchantId) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM audit_log
                        WHERE action = :action AND target_id = :targetId AND merchant_id = :merchantId
                        """)
                .param("action", action)
                .param("targetId", targetId)
                .param("merchantId", merchantId)
                .query(Integer.class)
                .single();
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

    private static long jsonLongField(String body, String field) {
        String value = jsonField(body, field);
        assertNotNull(value, field + " 缺失");
        return Long.parseLong(value);
    }

    private record Session(int status, String body, String cookieHeader, String csrfToken) {}
}
