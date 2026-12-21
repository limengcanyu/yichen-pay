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
 * 支付详情的退款记录（ADR 0066）：只带本支付单的退款、倒序、空态为空数组，以及商户级切片。
 *
 * <p>契约向后兼容 {@code ConsolePayment}，原有字段必须一字不改——本类逐个断言这些字段。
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
class PaymentDetailRefundsIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final String MERCHANT_ID = "MRC-PAY-DETAIL";
    private static final String OTHER_MERCHANT_ID = "MRC-PAY-OTHER";
    private static final String MERCHANT_USER = "payDetailUser";
    private static final String PASSWORD = "pass-123";
    private static final String ENDPOINT = "/api/console/payments/";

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
        seedMerchant(MERCHANT_ID, "pay-detail", "支付详情商户");
        seedMerchant(OTHER_MERCHANT_ID, "pay-other", "支付详情他商户");
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-PAY-DETAIL")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("支付详情带本单退款记录，倒序，不混入同商户其他支付单的退款")
    @SuppressWarnings("unchecked")
    void returnsRefundsOfThisPaymentOnly() {
        String paymentId = paidPayment(MERCHANT_ID, 10_000);
        String firstRefund = refund(paymentId, 3_000);
        String secondRefund = refund(paymentId, 7_000);
        // 同商户另一笔支付的退款，不得出现在本单详情里
        String otherPayment = paidPayment(MERCHANT_ID, 5_000);
        String otherRefund = refund(otherPayment, 1_000);
        Session admin = login("admin", "admin-pass");

        Map<String, Object> view = getJson(ENDPOINT + paymentId, admin.cookieHeader());

        assertEquals(paymentId, view.get("id"));
        assertEquals(MERCHANT_ID, view.get("merchantId"));
        assertEquals(10_000, ((Number) view.get("amountMinor")).longValue());
        assertEquals(10_000, ((Number) view.get("refundedMinor")).longValue(), "全额退完后累计退款等于支付金额");
        assertEquals("REFUNDED", view.get("status"));
        assertEquals("fake", view.get("provider"));

        List<Map<String, Object>> refunds = (List<Map<String, Object>>) view.get("refunds");
        assertEquals(2, refunds.size(), "只返回本支付单的两笔退款");
        List<String> ids = refunds.stream().map(r -> (String) r.get("id")).toList();
        assertTrue(ids.contains(firstRefund) && ids.contains(secondRefund));
        assertTrue(!ids.contains(otherRefund));
        assertEquals("SUCCEEDED", refunds.get(0).get("status"));
        assertEquals(
                java.util.Set.of(3_000L, 7_000L),
                refunds.stream()
                        .map(r -> ((Number) r.get("amountMinor")).longValue())
                        .collect(java.util.stream.Collectors.toSet()),
                "两笔退款金额都要在，且各是各的");
        assertTrue(
                ((String) refunds.get(0).get("createdAt"))
                                .compareTo((String) refunds.get(1).get("createdAt"))
                        >= 0,
                "退款记录按创建时间倒序，最新的在前");
        assertEquals(paymentId, refunds.get(0).get("paymentOrderId"));
        assertEquals(MERCHANT_ID, refunds.get(0).get("merchantId"));
    }

    @Test
    @DisplayName("没有退款时 refunds 为空数组，支付本体照旧返回")
    @SuppressWarnings("unchecked")
    void returnsEmptyRefundsWhenNone() {
        String paymentId = paidPayment(MERCHANT_ID, 8_800);
        Session admin = login("admin", "admin-pass");

        Map<String, Object> view = getJson(ENDPOINT + paymentId, admin.cookieHeader());

        assertEquals(paymentId, view.get("id"));
        assertEquals(8_800, ((Number) view.get("amountMinor")).longValue());
        assertEquals(0, ((Number) view.get("refundedMinor")).longValue());
        assertEquals("SUCCEEDED", view.get("status"));

        List<Map<String, Object>> refunds = (List<Map<String, Object>>) view.get("refunds");
        assertTrue(refunds != null && refunds.isEmpty(), "空态是空数组而不是 null，前端不用判空两种形态");
    }

    @Test
    @DisplayName("商户用户只能读本商户支付单，越权按 404 处理")
    void scopesByMerchant() {
        String ownPayment = paidPayment(MERCHANT_ID, 6_000);
        refund(ownPayment, 1_000);
        String otherPayment = paidPayment(OTHER_MERCHANT_ID, 6_000);
        Session merchant = login(MERCHANT_USER, PASSWORD);

        assertEquals(
                200,
                get(ENDPOINT + ownPayment, merchant.cookieHeader())
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                get(ENDPOINT + otherPayment, merchant.cookieHeader())
                        .getStatusCode()
                        .value(),
                "越权按不存在处理，不泄露存在性");
    }

    @Test
    @DisplayName("未登录读取支付详情返回 401")
    void rejectsAnonymousRead() {
        String paymentId = paidPayment(MERCHANT_ID, 6_000);

        assertEquals(401, get(ENDPOINT + paymentId, null).getStatusCode().value());
    }

    private String paidPayment(String merchantId, long amountMinor) {
        String id = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                merchantId, unique("M"), Money.ofMinor(amountMinor, CNY), "支付详情测试", unique("IDEM")));
        payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        return id;
    }

    private String refund(String paymentId, long amountMinor) {
        return payments.refund(new PaymentApplicationService.RefundCommand(
                null, paymentId, Money.ofMinor(amountMinor, CNY), unique("RIDEM"), "支付详情测试"));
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
        assertEquals(200, response.getStatusCode().value(), "读取支付详情应成功");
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
