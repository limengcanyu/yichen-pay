package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.core.money.Money;
import java.util.Currency;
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
 * 控制台关单（ADR 0083 / M58-2）：与开放 API 同一用例，商户自助、越权 404、动作写审计。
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
class ConsolePaymentCloseIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final String MERCHANT_ID = "MRC-PAY-CLOSE";
    private static final String OTHER_MERCHANT_ID = "MRC-PAY-CLOSE-OTHER";
    private static final String MERCHANT_USER = "payCloseUser";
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
    private PaymentApplicationService payments;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void seed() {
        seedMerchant(MERCHANT_ID, "pay-close", "关单商户");
        seedMerchant(OTHER_MERCHANT_ID, "pay-close-other", "关单他商户");
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-PAY-CLOSE")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("管理员关单：PAYING 转 CLOSED，并写一条 PAYMENT_CLOSE 审计")
    void closesPendingPaymentAndWritesAudit() {
        String orderNo = pendingPayment(MERCHANT_ID);
        Session admin = login("admin", "admin-pass");

        ResponseEntity<String> response = postJson("/api/console/payments/" + orderNo + "/close", admin, "");

        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains("\"status\":\"CLOSED\""), "响应应返回关闭后的支付单");
        assertEquals("CLOSED", payments.queryPayment(orderNo).status());
        assertEquals(1, auditCount("PAYMENT_CLOSE", orderNo));
    }

    @Test
    @DisplayName("商户用户能关本商户的单，关别的商户的单按不存在返回 404")
    void merchantClosesOwnOrderOnly() {
        String own = pendingPayment(MERCHANT_ID);
        String other = pendingPayment(OTHER_MERCHANT_ID);
        Session merchant = login(MERCHANT_USER, PASSWORD);

        assertEquals(
                200,
                postJson("/api/console/payments/" + own + "/close", merchant, "")
                        .getStatusCode()
                        .value());
        assertEquals("CLOSED", payments.queryPayment(own).status());

        ResponseEntity<String> denied = postJson("/api/console/payments/" + other + "/close", merchant, "");
        assertEquals(404, denied.getStatusCode().value());
        assertEquals("PAYING", payments.queryPayment(other).status(), "越权关单不能改变单据状态");
    }

    @Test
    @DisplayName("已支付单关单返回 409，状态保持 SUCCEEDED")
    void rejectsCloseForPaidOrder() {
        String orderNo = pendingPayment(MERCHANT_ID);
        payments.handleNotification("fake", "orderNo=" + orderNo + "&status=SUCCEEDED", Map.of());
        Session admin = login("admin", "admin-pass");

        ResponseEntity<String> response = postJson("/api/console/payments/" + orderNo + "/close", admin, "");

        assertEquals(409, response.getStatusCode().value());
        assertEquals("SUCCEEDED", payments.queryPayment(orderNo).status());
    }

    @Test
    @DisplayName("未登录关单返回 401，先取 CSRF 否则会被拦成 403")
    void requiresLogin() {
        String orderNo = pendingPayment(MERCHANT_ID);
        // CSRF 令牌与它对上的 cookie 必须成对带上：只给 header 会被 CSRF 拦成 403，
        // 那样测的就不是「未登录」而是「缺令牌」
        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        String token = jsonField(csrf.getBody(), "token");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        headers.add("X-XSRF-TOKEN", token);
        ResponseEntity<String> response = rest.exchange(
                "/api/console/payments/" + orderNo + "/close",
                HttpMethod.POST,
                new HttpEntity<>("", headers),
                String.class);

        assertEquals(401, response.getStatusCode().value());
        assertEquals("PAYING", payments.queryPayment(orderNo).status());
    }

    private String pendingPayment(String merchantId) {
        return payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                merchantId, "M-" + UUID.randomUUID(), Money.ofMinor(10_000, CNY), "关单测试", "IDEM-" + UUID.randomUUID()));
    }

    private long auditCount(String action, String targetId) {
        return jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = :action AND target_id = :targetId")
                .param("action", action)
                .param("targetId", targetId)
                .query(Long.class)
                .single();
    }

    private void seedMerchant(String id, String code, String name) {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", id)
                .param("code", code)
                .param("name", name)
                .update();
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
        assertTrue(response.getStatusCode().is2xxSuccessful(), "登录应成功: " + username);
        return new Session(cookieHeader(cookies), cookies.get("XSRF-TOKEN"));
    }

    private ResponseEntity<String> postJson(String path, Session session, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        if (session.xsrf() != null) {
            headers.add("X-XSRF-TOKEN", session.xsrf());
        }
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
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
        return null;
    }

    private record Session(String cookieHeader, String xsrf) {}
}
