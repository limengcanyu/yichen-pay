package io.github.rock.yichen.pay.app.console;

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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "yichen.console.admin.username=admin",
        "yichen.console.admin.password=admin-pass",
        "yichen.webhook.enabled=false",
        "yichen.refund.recovery-initial-delay-ms=3600000"
})
@Testcontainers
class ConsoleIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private static final String MERCHANT_A = "MRC-A";
    private static final String MERCHANT_B = "MRC-B";
    private static final String PAYMENT_A = "PO-CONSOLE-A";
    private static final String PAYMENT_B = "PO-CONSOLE-B";
    private static final String REFUND_A = "RF-CONSOLE-A";
    private static final String REFUND_B = "RF-CONSOLE-B";
    private static final String BATCH_ID = "RB-CONSOLE-1";
    private static final String PASSWORD = "merchant-pass";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void seed() {
        seedMerchant(MERCHANT_A, "a", "商户A");
        seedMerchant(MERCHANT_B, "b", "商户B");
        seedUser("USR-A", "userA", MERCHANT_A);
        seedUser("USR-B", "userB", MERCHANT_B);
        seedPayment(PAYMENT_A, MERCHANT_A, "MA-1");
        seedPayment(PAYMENT_B, MERCHANT_B, "MB-1");
        seedRefund(REFUND_A, PAYMENT_A);
        seedRefund(REFUND_B, PAYMENT_B);
        seedBatch();
    }

    @Test
    @DisplayName("未登录访问控制台接口返回 401")
    void rejectsAnonymousConsoleAccess() {
        ResponseEntity<String> response = rest.getForEntity("/api/console/payments", String.class);

        assertEquals(401, response.getStatusCode().value());
    }

    @Test
    @DisplayName("密码错误返回 401 且不建立会话")
    void rejectsWrongPassword() {
        Session session = attemptLogin("userA", "wrong-password");

        assertEquals(401, session.status());
    }

    @Test
    @DisplayName("登录成功返回用户角色与所属商户")
    void loginReturnsProfile() {
        Session session = attemptLogin("userA", PASSWORD);

        assertEquals(200, session.status());
        assertTrue(session.body().contains("MERCHANT_USER"));
        assertTrue(session.body().contains(MERCHANT_A));
    }

    @Test
    @DisplayName("商户用户只看到自己商户的支付单")
    void merchantSeesOnlyOwnPayments() {
        String cookie = login("userA", PASSWORD);

        ResponseEntity<String> response = get("/api/console/payments", cookie);

        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains(PAYMENT_A));
        assertFalse(response.getBody().contains(PAYMENT_B));
    }

    @Test
    @DisplayName("商户用户查看他商户支付单返回 404，避免泄露存在性")
    void merchantCannotReadOtherMerchantPayment() {
        String cookie = login("userA", PASSWORD);

        ResponseEntity<String> response = get("/api/console/payments/" + PAYMENT_B, cookie);

        assertEquals(404, response.getStatusCode().value());
    }

    @Test
    @DisplayName("商户用户无权访问商户列表")
    void merchantCannotListMerchants() {
        String cookie = login("userA", PASSWORD);

        ResponseEntity<String> response = get("/api/console/merchants", cookie);

        assertEquals(403, response.getStatusCode().value());
    }

    @Test
    @DisplayName("平台管理员可见全部商户的支付单与商户列表")
    void platformAdminSeesEverything() {
        String cookie = login("admin", "admin-pass");

        ResponseEntity<String> payments = get("/api/console/payments", cookie);
        assertEquals(200, payments.getStatusCode().value());
        assertTrue(payments.getBody().contains(PAYMENT_A));
        assertTrue(payments.getBody().contains(PAYMENT_B));

        ResponseEntity<String> merchants = get("/api/console/merchants", cookie);
        assertEquals(200, merchants.getStatusCode().value());
        assertTrue(merchants.getBody().contains(MERCHANT_A));
        assertTrue(merchants.getBody().contains(MERCHANT_B));
    }

    @Test
    @DisplayName("退出登录后会话失效")
    void logoutInvalidatesSession() {
        Session session = attemptLogin("userA", PASSWORD);

        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        ResponseEntity<String> logout = rest.postForEntity("/api/console/auth/logout",
                new HttpEntity<>(null, headers), String.class);
        assertEquals(204, logout.getStatusCode().value());

        ResponseEntity<String> after = get("/api/console/payments", session.cookieHeader());
        assertEquals(401, after.getStatusCode().value());
    }

    @Test
    @DisplayName("平台管理员可开通商户并创建可登录的商户用户")
    void adminCanCreateMerchantAndUser() {
        Session admin = attemptLogin("admin", "admin-pass");
        assertEquals(200, admin.status());

        String code = "c" + UUID.randomUUID().toString().substring(0, 8);
        String username = "u" + UUID.randomUUID().toString().substring(0, 8);

        ResponseEntity<String> merchant = postJson("/api/console/merchants",
                "{\"code\":\"" + code + "\",\"name\":\"新商户\"}", admin);
        assertEquals(201, merchant.getStatusCode().value());
        String merchantId = jsonField(merchant.getBody(), "id");
        assertNotNull(merchantId);

        ResponseEntity<String> user = postJson("/api/console/users",
                "{\"merchantId\":\"" + merchantId + "\",\"username\":\"" + username
                        + "\",\"password\":\"pass-123\"}", admin);
        assertEquals(201, user.getStatusCode().value());

        Session login = attemptLogin(username, "pass-123");
        assertEquals(200, login.status());
        assertTrue(login.body().contains(merchantId));
    }

    @Test
    @DisplayName("商户用户不能创建用户")
    void merchantCannotCreateUsers() {
        Session userA = attemptLogin("userA", PASSWORD);

        ResponseEntity<String> response = postJson("/api/console/users",
                "{\"merchantId\":\"" + MERCHANT_A + "\",\"username\":\"evil\",\"password\":\"pass\"}", userA);

        assertEquals(403, response.getStatusCode().value());
    }

    @Test
    @DisplayName("重复用户名返回 409")
    void duplicateUsernameRejected() {
        Session admin = attemptLogin("admin", "admin-pass");

        ResponseEntity<String> response = postJson("/api/console/users",
                "{\"merchantId\":\"" + MERCHANT_A + "\",\"username\":\"userA\",\"password\":\"pass-123\"}", admin);

        assertEquals(409, response.getStatusCode().value());
    }

    @Test
    @DisplayName("商户用户只看到自己商户的退款单")
    void merchantSeesOnlyOwnRefunds() {
        Session userA = attemptLogin("userA", PASSWORD);

        ResponseEntity<String> response = get("/api/console/refunds", userA.cookieHeader());

        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains(REFUND_A));
        assertFalse(response.getBody().contains(REFUND_B));
    }

    @Test
    @DisplayName("对账批次仅平台管理员可见")
    void reconciliationBatchesAreAdminOnly() {
        Session userA = attemptLogin("userA", PASSWORD);
        assertEquals(403, get("/api/console/reconciliation/batches", userA.cookieHeader())
                .getStatusCode().value());

        Session admin = attemptLogin("admin", "admin-pass");
        ResponseEntity<String> response = get("/api/console/reconciliation/batches", admin.cookieHeader());
        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains(BATCH_ID));
    }

    private String login(String username, String password) {
        Session session = attemptLogin(username, password);
        assertEquals(200, session.status(), "登录失败: " + session.body());
        assertNotNull(session.cookieHeader());
        return session.cookieHeader();
    }

    private Session attemptLogin(String username, String password) {
        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        String token = jsonField(csrf.getBody(), "token");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        headers.add("X-XSRF-TOKEN", token);

        ResponseEntity<String> response = rest.postForEntity("/api/console/auth/login",
                new HttpEntity<>("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}", headers),
                String.class);
        collectCookies(response, cookies);
        return new Session(response.getStatusCode().value(), response.getBody(),
                cookieHeader(cookies), cookies.get("XSRF-TOKEN"));
    }

    private ResponseEntity<String> get(String path, String cookie) {
        HttpHeaders headers = new HttpHeaders();
        if (cookie != null && !cookie.isBlank()) {
            headers.add(HttpHeaders.COOKIE, cookie);
        }
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    private void seedMerchant(String id, String code, String name) {
        jdbc.sql("""
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO NOTHING
                        """)
                .param("id", id)
                .param("code", code)
                .param("name", name)
                .update();
    }

    private void seedUser(String id, String username, String merchantId) {
        jdbc.sql("""
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", id)
                .param("merchantId", merchantId)
                .param("username", username)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    private void seedPayment(String id, String merchantId, String merchantOrderNo) {
        jdbc.sql("""
                        INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,
                                                   amount_minor, currency, status, provider, channel_trade_no,
                                                   refunded_minor, created_at, updated_at)
                        VALUES (:id, :merchantId, :merchantOrderNo, :idem, 1000, 'CNY', 'SUCCEEDED', 'fake',
                                :channelTradeNo, 0, now(), now())
                        ON CONFLICT DO NOTHING
                        """)
                .param("id", id)
                .param("merchantId", merchantId)
                .param("merchantOrderNo", merchantOrderNo)
                .param("idem", "idem-" + id)
                .param("channelTradeNo", "fake-" + id)
                .update();
    }

    private ResponseEntity<String> postJson(String path, String body, Session session) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        return rest.postForEntity(path, new HttpEntity<>(body, headers), String.class);
    }

    private void seedRefund(String id, String paymentOrderId) {
        jdbc.sql("""
                        INSERT INTO refund_order (id, payment_order_id, idempotency_key, amount_minor, currency,
                                                  status, channel_refund_no, created_at, updated_at)
                        VALUES (:id, :paymentOrderId, :idem, 500, 'CNY', 'SUCCEEDED', :channelRefundNo,
                                now(), now())
                        ON CONFLICT DO NOTHING
                        """)
                .param("id", id)
                .param("paymentOrderId", paymentOrderId)
                .param("idem", "idem-" + id)
                .param("channelRefundNo", "fake-" + id)
                .update();
    }

    private void seedBatch() {
        jdbc.sql("""
                        INSERT INTO recon_batch (id, biz_date, provider, status, total_count, matched_count,
                                                 diff_count, created_at, completed_at)
                        VALUES (:id, DATE '2026-12-01', 'fake', 'COMPLETED', 2, 1, 1, now(), now())
                        ON CONFLICT DO NOTHING
                        """)
                .param("id", BATCH_ID)
                .update();
    }

    private static void collectCookies(ResponseEntity<?> response, Map<String, String> cookies) {
        List<String> setCookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        if (setCookies == null) {
            return;
        }
        for (String setCookie : setCookies) {
            String pair = setCookie.split(";", 2)[0];
            int separator = pair.indexOf('=');
            if (separator > 0) {
                cookies.put(pair.substring(0, separator), pair.substring(separator + 1));
            }
        }
    }

    private static String cookieHeader(Map<String, String> cookies) {
        return cookies.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .collect(Collectors.joining("; "));
    }

    private static String jsonField(String body, String field) {
        if (body == null) {
            return null;
        }
        Matcher matcher = Pattern.compile("\"" + field + "\"\\s*:\\s*\"([^\"]*)\"").matcher(body);
        return matcher.find() ? matcher.group(1) : null;
    }

    private record Session(int status, String body, String cookieHeader, String csrfToken) {
    }
}
