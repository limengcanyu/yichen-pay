package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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
 * 退款详情（ADR 0065）：本体 + 来源支付单摘要 + 凭证摘要，以及商户级切片。
 *
 * <p>凭证缺失只让 {@code ledger} 为空，不改变状态与金额的如实返回——「该不该有凭证」归 ADR 0063 的巡检。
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
class RefundDetailIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final String MERCHANT_ID = "MRC-REFUND-DETAIL";
    private static final String OTHER_MERCHANT_ID = "MRC-REFUND-OTHER";
    private static final String MERCHANT_USER = "refundDetailUser";
    private static final String PASSWORD = "pass-123";
    private static final String ENDPOINT = "/api/console/refunds/";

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
        seedMerchant(MERCHANT_ID, "refund-detail", "退款详情商户");
        seedMerchant(OTHER_MERCHANT_ID, "refund-other", "退款详情他商户");
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-REFUND-DETAIL")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("退款成功后详情给出本体、来源支付单摘要与凭证摘要")
    @SuppressWarnings("unchecked")
    void returnsRefundWithPaymentAndLedger() {
        String paymentId = paidPayment(MERCHANT_ID, 10_000);
        String refundId = refund(paymentId, 4_000);
        Session admin = login("admin", "admin-pass");

        Map<String, Object> view = getJson(ENDPOINT + refundId, admin.cookieHeader());

        assertEquals(refundId, view.get("id"));
        assertEquals(paymentId, view.get("paymentOrderId"));
        assertEquals(MERCHANT_ID, view.get("merchantId"));
        assertEquals(4_000, ((Number) view.get("amountMinor")).longValue());
        assertEquals("CNY", view.get("currency"));
        assertEquals("SUCCEEDED", view.get("status"));

        Map<String, Object> payment = (Map<String, Object>) view.get("payment");
        assertEquals(paymentId, payment.get("id"));
        assertEquals(10_000, ((Number) payment.get("amountMinor")).longValue());
        assertEquals(4_000, ((Number) payment.get("refundedMinor")).longValue(), "支付单摘要要带累计退款");
        assertEquals("PARTIALLY_REFUNDED", payment.get("status"));
        assertEquals("fake", payment.get("provider"));

        Map<String, Object> ledger = (Map<String, Object>) view.get("ledger");
        assertNotNull(ledger, "退款成功必须有凭证");
        assertEquals("JE-REFUND-" + refundId, ledger.get("entryNo"));
        assertEquals(
                ((Number) ledger.get("debitMinor")).longValue(),
                ((Number) ledger.get("creditMinor")).longValue(),
                "凭证必须借贷平衡");
        assertEquals(4_000, ((Number) ledger.get("debitMinor")).longValue());
    }

    @Test
    @DisplayName("凭证被删除时 ledger 为空，状态与金额仍如实返回")
    @SuppressWarnings("unchecked")
    void leavesLedgerNullWhenEntryMissing() {
        String paymentId = paidPayment(MERCHANT_ID, 10_000);
        String refundId = refund(paymentId, 10_000);
        deleteEntry("JE-REFUND-" + refundId);
        Session admin = login("admin", "admin-pass");

        Map<String, Object> view = getJson(ENDPOINT + refundId, admin.cookieHeader());

        assertNull(view.get("ledger"), "没有凭证就是没有，页面按「未入账」展示");
        assertEquals("SUCCEEDED", view.get("status"), "详情不替代巡检判定，状态照实返回");
        assertEquals(10_000, ((Number) view.get("amountMinor")).longValue());
        assertNotNull(view.get("payment"));
    }

    @Test
    @DisplayName("商户用户只读本商户退款单，越权按 404 处理")
    void scopesByMerchant() {
        String ownPayment = paidPayment(MERCHANT_ID, 10_000);
        String ownRefund = refund(ownPayment, 3_000);
        String otherPayment = paidPayment(OTHER_MERCHANT_ID, 10_000);
        String otherRefund = refund(otherPayment, 3_000);
        Session merchant = login(MERCHANT_USER, PASSWORD);

        assertEquals(
                200,
                get(ENDPOINT + ownRefund, merchant.cookieHeader())
                        .getStatusCode()
                        .value());
        assertEquals(
                404,
                get(ENDPOINT + otherRefund, merchant.cookieHeader())
                        .getStatusCode()
                        .value(),
                "越权按不存在处理，不泄露存在性");
    }

    @Test
    @DisplayName("未登录读取退款详情返回 401")
    void rejectsAnonymousRead() {
        String paymentId = paidPayment(MERCHANT_ID, 10_000);
        String refundId = refund(paymentId, 1_000);

        assertEquals(401, get(ENDPOINT + refundId, null).getStatusCode().value());
    }

    private String paidPayment(String merchantId, long amountMinor) {
        String id = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                merchantId, unique("M"), Money.ofMinor(amountMinor, CNY), "退款详情测试", unique("IDEM")));
        payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        return id;
    }

    private String refund(String paymentId, long amountMinor) {
        return payments.refund(new PaymentApplicationService.RefundCommand(
                null, paymentId, Money.ofMinor(amountMinor, CNY), unique("RIDEM"), "退款详情测试"));
    }

    private void deleteEntry(String entryNo) {
        jdbc.sql("DELETE FROM journal_line WHERE entry_no = :entryNo")
                .param("entryNo", entryNo)
                .update();
        assertEquals(
                1,
                jdbc.sql("DELETE FROM journal_entry WHERE entry_no = :entryNo")
                        .param("entryNo", entryNo)
                        .update());
        assertTrue(jdbc.sql("SELECT COUNT(*) FROM journal_entry WHERE entry_no = :entryNo")
                        .param("entryNo", entryNo)
                        .query(Integer.class)
                        .single()
                == 0);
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
        assertEquals(200, response.getStatusCode().value(), "读取退款详情应成功");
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
