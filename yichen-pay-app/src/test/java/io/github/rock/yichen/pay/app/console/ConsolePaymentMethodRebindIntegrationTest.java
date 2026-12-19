package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * 控制台换卡入口（ADR 0048）：绑定即替换、响应脱敏、商户切片与审计留痕。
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
class ConsolePaymentMethodRebindIntegrationTest {

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final Instant PERIOD_START = BASE.minus(10, ChronoUnit.DAYS);
    private static final Instant PERIOD_END = BASE.plus(20, ChronoUnit.DAYS);
    private static final Instant TRIAL_END = BASE.plus(5, ChronoUnit.DAYS);
    private static final String MERCHANT_A = "MRC-REBIND-A";
    private static final String MERCHANT_B = "MRC-REBIND-B";
    private static final String PASSWORD = "pass-123";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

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
    @DisplayName("控制台换卡：新方法生效、旧方法吊销、响应不含 token 并写审计")
    void bindsAndReplacesPaymentMethod() {
        String subscriptionId = newSubscription(null);
        Session admin = login("admin", "admin-pass");
        assertEquals(200, admin.status());

        // 先在开放 API 绑一张卡，再用控制台换掉
        rest.postForEntity(
                "/api/subscriptions/" + subscriptionId + "/payment-methods",
                Map.of("provider", "fake", "token", "tok_old", "brand", "visa", "last4", "4242"),
                Map.class);
        String oldMethodId = activeMethodId(subscriptionId);

        ResponseEntity<String> rebind = postJson(
                "/api/console/billing/subscriptions/" + subscriptionId + "/payment-method",
                admin,
                bindBody("fake", "tok_new", "visa", "1881", 7, 2031));
        assertEquals(200, rebind.getStatusCode().value());
        assertEquals("fake", jsonField(rebind.getBody(), "provider"));
        assertEquals("1881", jsonField(rebind.getBody(), "last4"));
        assertEquals("ACTIVE", jsonField(rebind.getBody(), "status"));
        assertFalse(rebind.getBody().contains("tok_new"), "响应不得返回渠道 token");

        String newMethodId = jsonField(rebind.getBody(), "id");
        assertFalse(newMethodId.equals(oldMethodId));
        assertEquals(1, activeMethodCount(subscriptionId));
        assertEquals("REVOKED", methodStatus(oldMethodId));
        assertEquals("ACTIVE", methodStatus(newMethodId));

        List<String> audits = jdbc.sql(
                        "SELECT detail FROM audit_log WHERE action = 'PAYMENT_METHOD_BIND' AND target_id = :id")
                .param("id", subscriptionId)
                .query(String.class)
                .list();
        assertEquals(1, audits.size());
        assertTrue(audits.get(0).contains("1881"));
        assertFalse(audits.get(0).contains("tok_new"), "审计不得记录渠道 token");
    }

    @Test
    @DisplayName("商户用户只能给本商户订阅换卡，越权 404、未注册渠道 400")
    void merchantScopedAndProviderValidated() {
        seedMerchant(MERCHANT_A);
        seedMerchant(MERCHANT_B);
        String ownSubscriptionId = newSubscription(MERCHANT_A);
        String otherSubscriptionId = newSubscription(MERCHANT_B);
        Session merchant = login(seedUser(MERCHANT_A, "rebind-user"), PASSWORD);
        assertEquals(200, merchant.status());

        assertEquals(
                200,
                postJson(
                                "/api/console/billing/subscriptions/" + ownSubscriptionId + "/payment-method",
                                merchant,
                                bindBody("fake", "tok_own", "visa", "4242", 12, 2030))
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                postJson(
                                "/api/console/billing/subscriptions/" + otherSubscriptionId + "/payment-method",
                                merchant,
                                bindBody("fake", "tok_other", "visa", "4242", 12, 2030))
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                postJson(
                                "/api/console/billing/subscriptions/SUB-NOT-EXISTS/payment-method",
                                merchant,
                                bindBody("fake", "tok_missing", "visa", "4242", 12, 2030))
                        .getStatusCode()
                        .value());
        assertEquals(
                400,
                postJson(
                                "/api/console/billing/subscriptions/" + ownSubscriptionId + "/payment-method",
                                merchant,
                                bindBody("no-such-provider", "tok_bad", "visa", "4242", 12, 2030))
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("未登录换卡返回 401（带 CSRF 凭证时由鉴权拦下，而不是 CSRF 的 403）")
    void rejectsAnonymous() {
        String subscriptionId = newSubscription(null);
        // 先取 CSRF，过掉 CSRF 校验这一层，才能验证鉴权自身返回 401
        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        Session anonymous = new Session(0, null, cookieHeader(cookies), jsonField(csrf.getBody(), "token"));

        assertEquals(
                401,
                postJson(
                                "/api/console/billing/subscriptions/" + subscriptionId + "/payment-method",
                                anonymous,
                                bindBody("fake", "tok_anon", "visa", "4242", 12, 2030))
                        .getStatusCode()
                        .value());
    }

    private String newSubscription(String merchantId) {
        return subscriptions.createSubscription(new CreateSubscriptionCommand(
                "C-" + UUID.randomUUID(), "PRO", 19900, "CNY", PERIOD_START, PERIOD_END, TRIAL_END, merchantId));
    }

    private String activeMethodId(String subscriptionId) {
        return jdbc.sql("SELECT id FROM subscription_payment_method WHERE subscription_id = :id AND status = 'ACTIVE'")
                .param("id", subscriptionId)
                .query(String.class)
                .single();
    }

    private long activeMethodCount(String subscriptionId) {
        return jdbc.sql(
                        "SELECT COUNT(*) FROM subscription_payment_method WHERE subscription_id = :id AND status = 'ACTIVE'")
                .param("id", subscriptionId)
                .query(Long.class)
                .single();
    }

    private String methodStatus(String paymentMethodId) {
        return jdbc.sql("SELECT status FROM subscription_payment_method WHERE id = :id")
                .param("id", paymentMethodId)
                .query(String.class)
                .single();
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
                .param("name", "换卡商户 " + id)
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

    private static String bindBody(
            String provider, String token, String brand, String last4, int expMonth, int expYear) {
        return "{\"provider\":\"" + provider + "\",\"token\":\"" + token + "\",\"brand\":\"" + brand + "\",\"last4\":\""
                + last4 + "\",\"expMonth\":" + expMonth + ",\"expYear\":" + expYear + "}";
    }

    private ResponseEntity<String> postJson(String path, Session session, String body) {
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, jsonHeaders(session)), String.class);
    }

    private static HttpHeaders jsonHeaders(Session session) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (session != null) {
            headers.add(HttpHeaders.COOKIE, session.cookieHeader());
            headers.add("X-XSRF-TOKEN", session.csrfToken());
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
