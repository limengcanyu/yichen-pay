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
 * 退款列表按支付单过滤（ADR 0067）：`paymentId` 与 `status` 是可组合的等值条件，
 * 越权命中也只是空结果（不返回 404，列表语义下「没有」与「不是你的」同一件事）。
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
class RefundPaymentFilterIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final String MERCHANT_ID = "MRC-REFUND-FILTER";
    private static final String OTHER_MERCHANT_ID = "MRC-REFUND-FILTER-OTHER";
    private static final String MERCHANT_USER = "refundFilterUser";
    private static final String PASSWORD = "pass-123";
    private static final String ENDPOINT = "/api/console/refunds";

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
        seedMerchant(MERCHANT_ID, "refund-filter", "退款筛商户");
        seedMerchant(OTHER_MERCHANT_ID, "refund-filter-other", "退款筛他商户");
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-REFUND-FILTER")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("传 paymentId 只返回该支付单的退款，同商户其他支付单的退款不混入")
    @SuppressWarnings("unchecked")
    void filtersByPayment() {
        String paymentId = paidPayment(MERCHANT_ID, 10_000);
        refund(paymentId, 3_000);
        refund(paymentId, 7_000);
        String otherPayment = paidPayment(MERCHANT_ID, 5_000);
        refund(otherPayment, 1_000);
        Session admin = login("admin", "admin-pass");

        Map<String, Object> page = getJson(ENDPOINT + "?paymentId=" + paymentId, admin.cookieHeader());

        assertEquals(2, ((Number) page.get("total")).longValue(), "只算这一笔支付的退款");
        List<Map<String, Object>> items = (List<Map<String, Object>>) page.get("items");
        assertEquals(2, items.size());
        assertTrue(items.stream().allMatch(item -> paymentId.equals(item.get("paymentOrderId"))));
    }

    @Test
    @DisplayName("paymentId 与 status 可组合，两个条件同时生效")
    @SuppressWarnings("unchecked")
    void combinesWithStatus() {
        String paymentId = paidPayment(MERCHANT_ID, 10_000);
        refund(paymentId, 2_000);
        Session admin = login("admin", "admin-pass");

        Map<String, Object> succeeded =
                getJson(ENDPOINT + "?paymentId=" + paymentId + "&status=SUCCEEDED", admin.cookieHeader());
        assertEquals(1, ((Number) succeeded.get("total")).longValue());

        Map<String, Object> failed =
                getJson(ENDPOINT + "?paymentId=" + paymentId + "&status=FAILED", admin.cookieHeader());
        assertEquals(0, ((Number) failed.get("total")).longValue(), "状态不匹配时不返回这一笔");
        List<Map<String, Object>> items = (List<Map<String, Object>>) failed.get("items");
        assertTrue(items.isEmpty());
    }

    @Test
    @DisplayName("商户用户传他商户的 paymentId 得到空列表，而不是 404 或他人数据")
    @SuppressWarnings("unchecked")
    void scopesByMerchantWithEmptyResult() {
        String otherPayment = paidPayment(OTHER_MERCHANT_ID, 9_000);
        refund(otherPayment, 1_000);
        Session merchant = login(MERCHANT_USER, PASSWORD);

        Map<String, Object> page = getJson(ENDPOINT + "?paymentId=" + otherPayment, merchant.cookieHeader());

        assertEquals(0, ((Number) page.get("total")).longValue(), "越权等于没有，列表语义下不做 404");
        assertTrue(((List<Map<String, Object>>) page.get("items")).isEmpty());
    }

    @Test
    @DisplayName("未登录查询退款列表返回 401")
    void rejectsAnonymousRead() {
        assertEquals(401, get(ENDPOINT, null).getStatusCode().value());
    }

    private String paidPayment(String merchantId, long amountMinor) {
        String id = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                merchantId, unique("M"), Money.ofMinor(amountMinor, CNY), "退款筛测试", unique("IDEM")));
        payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        return id;
    }

    private String refund(String paymentId, long amountMinor) {
        return payments.refund(new PaymentApplicationService.RefundCommand(
                null, paymentId, Money.ofMinor(amountMinor, CNY), unique("RIDEM"), "退款筛测试"));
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

    @SuppressWarnings("unchecked")
    private Map<String, Object> getJson(String path, String cookie) {
        ResponseEntity<Map> response =
                rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value(), "查询退款列表应成功");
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
                response.getStatusCode().value(), cookieHeader(cookies), cookies.getOrDefault("XSRF-TOKEN", token));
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

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    private record Session(int status, String cookieHeader, String csrfToken) {}
}
