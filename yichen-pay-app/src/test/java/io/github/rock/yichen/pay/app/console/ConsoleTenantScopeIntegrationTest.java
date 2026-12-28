package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.IssueInvoiceCommand;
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

/**
 * 控制台读接口的租户切片（ADR 0196）：守卫 {@code check_console_tenant_scope.py} 证明「代码里有
 * tenantScope」，这里证明「切片真的生效」。
 *
 * <p>四件事：商户用户只看到本商户的行；传别家的 {@code ?merchantId=} 不能放宽（切片优先于参数）；
 * 跨商户的运营视图对商户是 403、对管理员是 200（M148 之前 coverage 的门禁写错成 POST 从未命中，
 * drift-scan 压根没有 matcher，两条只靠方法体判断兜住）；管理员看到全平台。</p>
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
class ConsoleTenantScopeIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Instant BASE = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private static final Instant PERIOD_START = BASE.minus(10, ChronoUnit.DAYS);
    private static final Instant PERIOD_END = BASE.plus(20, ChronoUnit.DAYS);
    private static final Instant TRIAL_END = BASE.plus(5, ChronoUnit.DAYS);
    private static final Instant DUE_AT = BASE.plus(3, ChronoUnit.DAYS);

    private static final String MERCHANT_A = "MRC-SCOPE-A";
    private static final String MERCHANT_B = "MRC-SCOPE-B";
    private static final String USER_A = "scopeUserA";
    private static final String USER_B = "scopeUserB";
    private static final String PASSWORD = "pass-123";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private SubscriptionApplicationService subscriptions;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void seedMerchants() {
        seedMerchant(MERCHANT_A);
        seedMerchant(MERCHANT_B);
    }

    @Test
    @DisplayName("商户用户读列表只看到本商户：订阅与账单都只剩自己的行")
    @SuppressWarnings("unchecked")
    void merchantUserSeesOnlyOwnRows() {
        String subscriptionA = newSubscription(MERCHANT_A);
        String subscriptionB = newSubscription(MERCHANT_B);
        issueInvoice(subscriptionA);
        issueInvoice(subscriptionB);
        seedMerchantUser(MERCHANT_A, USER_A, "USR-SCOPE-A");
        Session merchant = login(USER_A, PASSWORD);
        assertEquals(200, merchant.status());

        Map<String, Object> subs = getJson("/api/console/billing/subscriptions", merchant.cookieHeader());
        List<Map<String, Object>> subItems = (List<Map<String, Object>>) subs.get("items");
        assertEquals(1, subItems.size(), "商户 A 只该看到自己那一行");
        assertEquals(subscriptionA, subItems.get(0).get("id"));
        assertEquals(MERCHANT_A, subItems.get(0).get("merchantId"));

        Map<String, Object> invoices = getJson("/api/console/billing/invoices", merchant.cookieHeader());
        List<Map<String, Object>> invoiceItems = (List<Map<String, Object>>) invoices.get("items");
        assertEquals(1, invoiceItems.size());
        assertEquals(MERCHANT_A, invoiceItems.get(0).get("merchantId"));
        assertFalse(invoiceItems.stream().anyMatch(row -> MERCHANT_B.equals(row.get("merchantId"))), "别家的账单一条都不许出现");
    }

    @Test
    @DisplayName("商户用户传别家的 merchantId 参数不能放宽：切片优先于查询参数")
    @SuppressWarnings("unchecked")
    void merchantQueryParameterCannotWidenScope() {
        String subscriptionA = newSubscription(MERCHANT_A);
        newSubscription(MERCHANT_B);
        issueInvoice(subscriptionA);
        seedMerchantUser(MERCHANT_A, USER_A, "USR-SCOPE-A");
        Session merchant = login(USER_A, PASSWORD);

        Map<String, Object> subs =
                getJson("/api/console/billing/subscriptions?merchantId=" + MERCHANT_B, merchant.cookieHeader());
        List<Map<String, Object>> subItems = (List<Map<String, Object>>) subs.get("items");
        assertEquals(1, subItems.size(), "传别家 merchantId 也只是自己的行");
        assertEquals(subscriptionA, subItems.get(0).get("id"));

        Map<String, Object> invoices =
                getJson("/api/console/billing/invoices?merchantId=" + MERCHANT_B, merchant.cookieHeader());
        List<Map<String, Object>> invoiceItems = (List<Map<String, Object>>) invoices.get("items");
        assertEquals(1, invoiceItems.size(), "传别家 merchantId 仍然只返回本商户那一张账单");
        assertTrue(invoiceItems.stream().allMatch(row -> MERCHANT_A.equals(row.get("merchantId"))), "别家的账单一条都不许被带出来");
    }

    @Test
    @DisplayName("跨商户运营视图对商户是 403、对管理员是 200")
    void crossMerchantViewsAreAdminOnly() {
        seedMerchantUser(MERCHANT_A, USER_A, "USR-SCOPE-A");
        Session merchant = login(USER_A, PASSWORD);
        Session admin = login("admin", "admin-pass");

        String month = BASE.atZone(java.time.ZoneId.of("Asia/Shanghai"))
                .toLocalDate()
                .toString()
                .substring(0, 7);
        String coverage = "/api/console/settlements/monthly/statements/coverage?month=" + month + "&currency=CNY";
        String driftScan = "/api/console/settlements/monthly/statements/drift-scan?month=" + month + "&currency=CNY";

        assertEquals(403, get(coverage, merchant.cookieHeader()).getStatusCode().value());
        assertEquals(
                403, get(driftScan, merchant.cookieHeader()).getStatusCode().value());
        assertEquals(200, get(coverage, admin.cookieHeader()).getStatusCode().value());
        assertEquals(200, get(driftScan, admin.cookieHeader()).getStatusCode().value());

        // 管理员端点同样在安全配置里显式声明门禁，不能靠方法体兜
        assertEquals(
                403,
                get("/api/console/merchants", merchant.cookieHeader())
                        .getStatusCode()
                        .value());
        assertEquals(
                200,
                get("/api/console/merchants", admin.cookieHeader())
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("管理员读列表能看到两个商户的行，也可按 merchantId 收窄")
    @SuppressWarnings("unchecked")
    void adminSeesAllMerchants() {
        newSubscription(MERCHANT_A);
        String subscriptionB = newSubscription(MERCHANT_B);
        Session admin = login("admin", "admin-pass");

        Map<String, Object> all = getJson("/api/console/billing/subscriptions", admin.cookieHeader());
        List<Map<String, Object>> items = (List<Map<String, Object>>) all.get("items");
        assertTrue(items.stream().anyMatch(row -> MERCHANT_A.equals(row.get("merchantId"))), "管理员默认全平台，A 的行必须在");
        assertTrue(items.stream().anyMatch(row -> MERCHANT_B.equals(row.get("merchantId"))));

        Map<String, Object> narrowed =
                getJson("/api/console/billing/subscriptions?merchantId=" + MERCHANT_B, admin.cookieHeader());
        List<Map<String, Object>> narrowedItems = (List<Map<String, Object>>) narrowed.get("items");
        assertEquals(1, narrowedItems.size(), "管理员传 merchantId 是收窄，不是切片");
        assertEquals(subscriptionB, narrowedItems.get(0).get("id"));
    }

    private String newSubscription(String merchantId) {
        return subscriptions.createSubscription(new CreateSubscriptionCommand(
                "C-" + UUID.randomUUID(), "PRO", 19900, "CNY", PERIOD_START, PERIOD_END, TRIAL_END, merchantId));
    }

    private String issueInvoice(String subscriptionId) {
        return subscriptions.issueInvoice(subscriptionId, new IssueInvoiceCommand(DUE_AT));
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
                .param("name", "切片商户 " + merchantId)
                .update();
    }

    private void seedMerchantUser(String merchantId, String username, String userId) {
        seedMerchant(merchantId);
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", userId)
                .param("merchantId", merchantId)
                .param("username", username)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getJson(String path, String cookie) {
        ResponseEntity<Map> response =
                rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value(), "读列表应返回 200：" + path);
        return response.getBody();
    }

    private ResponseEntity<String> get(String path, String cookie) {
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(cookie)), String.class);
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
