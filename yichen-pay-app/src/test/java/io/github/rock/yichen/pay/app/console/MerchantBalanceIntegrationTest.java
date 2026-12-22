package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.core.money.Money;
import java.util.Currency;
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

/**
 * 商户待结算净额（ADR 0091）：账本没有商户维度，商户由凭证号反查业务单；
 * 孤儿凭证归不了商户，因此各行净额之和可能小于全表 2201 净额。
 *
 * <p>基类每个测试方法前清空全部业务表，可以对聚合结果做绝对断言。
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
class MerchantBalanceIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final String ENDPOINT = "/api/console/billing/merchant-balances";
    private static final String DEFAULT_MERCHANT = "MRC-DEFAULT";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private PaymentApplicationService payments;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("空账时没有商户行")
    void reportsEmptyLedger() {
        Map<String, Object> view = getJson(ENDPOINT, login());
        assertEquals(0, ((Number) view.get("checkedMerchants")).intValue());
        assertTrue(((List<Object>) view.get("rows")).isEmpty());
    }

    @Test
    @DisplayName("收款减退款得到待结算净额，凭证数按凭证条数算")
    void netsPaidMinusRefunded() {
        String paymentId = paidPayment(10_000);
        refund(paymentId, 4_000);

        Map<String, Object> view = getJson(ENDPOINT, login());
        assertEquals(1, ((Number) view.get("checkedMerchants")).intValue());

        List<Map<String, Object>> rows = (List<Map<String, Object>>) view.get("rows");
        assertEquals(1, rows.size());
        Map<String, Object> row = rows.get(0);
        assertEquals(DEFAULT_MERCHANT, row.get("merchantId"));
        assertEquals("默认商户", row.get("merchantName"));
        assertEquals("CNY", row.get("currency"));
        assertEquals(10_000L, ((Number) row.get("paidMinor")).longValue());
        assertEquals(4_000L, ((Number) row.get("refundedMinor")).longValue());
        assertEquals(6_000L, ((Number) row.get("payableMinor")).longValue());
        // 一张支付凭证 + 一张退款凭证
        assertEquals(2, ((Number) row.get("entryCount")).intValue());
    }

    @Test
    @DisplayName("孤儿凭证归不了商户，不进任何一行")
    void excludesOrphanEntries() {
        paidPayment(10_000);
        // 凭证还在、业务单被删：净额之和会小于全表 2201 净额
        jdbc.sql("INSERT INTO journal_entry (entry_no, occurred_at, created_at) "
                        + "VALUES ('JE-PAY-GHOST', now(), now())")
                .update();
        jdbc.sql("INSERT INTO journal_line (entry_no, account_code, direction, amount_minor, currency) "
                        + "VALUES ('JE-PAY-GHOST', '2201', 'CREDIT', 50_000, 'CNY'), "
                        + "('JE-PAY-GHOST', '1101', 'DEBIT', 50_000, 'CNY')")
                .update();

        Map<String, Object> view = getJson(ENDPOINT, login());
        List<Map<String, Object>> rows = (List<Map<String, Object>>) view.get("rows");
        assertEquals(1, rows.size());
        assertEquals(10_000L, ((Number) rows.get(0).get("payableMinor")).longValue(), "孤儿不计入商户净额");
    }

    @Test
    @DisplayName("按净额绝对值倒序，limit 截断只影响行数不影响商户计数")
    void ordersByAbsoluteNetAndTruncates() {
        paidPayment(1_000);
        paidPayment(90_000);
        paidPayment(9_000);
        // 造第二个商户，净额更大
        String big = paidPayment(500_000);
        jdbc.sql("INSERT INTO merchant (id, code, name, status, created_at, updated_at) "
                        + "VALUES ('MRC-BIG', 'BIG', '大商户', 'ACTIVE', now(), now()) "
                        + "ON CONFLICT (id) DO NOTHING")
                .update();
        jdbc.sql("UPDATE payment_order SET merchant_id = 'MRC-BIG' WHERE id = :id")
                .param("id", big)
                .update();

        Map<String, Object> view = getJson(ENDPOINT + "?limit=1", login());
        assertEquals(2, ((Number) view.get("checkedMerchants")).intValue(), "商户计数不受 limit 影响");

        List<Map<String, Object>> rows = (List<Map<String, Object>>) view.get("rows");
        assertEquals(1, rows.size());
        assertEquals("MRC-BIG", rows.get(0).get("merchantId"));
        assertEquals(500_000L, ((Number) rows.get(0).get("payableMinor")).longValue());
    }

    @Test
    @DisplayName("退款沿原支付单归属商户，不落到默认商户")
    void refundFollowsOriginalMerchant() {
        jdbc.sql("INSERT INTO merchant (id, code, name, status, created_at, updated_at) "
                        + "VALUES ('MRC-BIG', 'BIG', '大商户', 'ACTIVE', now(), now())")
                .update();
        String paymentId = paidPayment(10_000);
        jdbc.sql("UPDATE payment_order SET merchant_id = 'MRC-BIG' WHERE id = :id")
                .param("id", paymentId)
                .update();
        refund(paymentId, 4_000);

        Map<String, Object> view = getJson(ENDPOINT, login());
        List<Map<String, Object>> rows = (List<Map<String, Object>>) view.get("rows");
        assertEquals(1, rows.size(), "退款单没有 merchant_id，必须沿原支付单归属，不能另起一行");
        assertEquals("MRC-BIG", rows.get(0).get("merchantId"));
        assertEquals("大商户", rows.get(0).get("merchantName"));
        assertEquals(6_000L, ((Number) rows.get(0).get("payableMinor")).longValue());
    }

    @Test
    @DisplayName("未登录访问商户净额返回 401")
    void rejectsAnonymous() {
        ResponseEntity<String> response =
                rest.exchange(ENDPOINT, HttpMethod.GET, new HttpEntity<>(new HttpHeaders()), String.class);
        assertEquals(401, response.getStatusCode().value());
    }

    private String paidPayment(long amountMinor) {
        String id = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null, unique("M"), Money.ofMinor(amountMinor, CNY), "商户净额测试", unique("IDEM")));
        payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        return id;
    }

    private void refund(String paymentId, long amountMinor) {
        payments.refund(new PaymentApplicationService.RefundCommand(
                null, paymentId, Money.ofMinor(amountMinor, CNY), unique("RIDEM"), "商户净额退款"));
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private Map<String, Object> getJson(String path, String cookie) {
        ResponseEntity<Map> response =
                rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value(), "读取商户净额应成功");
        return response.getBody();
    }

    private String login() {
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
                new HttpEntity<>("{\"username\":\"admin\",\"password\":\"admin-pass\"}", headers),
                String.class);
        collectCookies(response, cookies);
        assertEquals(200, response.getStatusCode().value(), "管理员应能登录");
        return cookieHeader(cookies);
    }

    private static void collectCookies(ResponseEntity<?> response, Map<String, String> cookies) {
        List<String> setCookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        if (setCookies == null) {
            return;
        }
        for (String raw : setCookies) {
            int eq = raw.indexOf('=');
            int semi = raw.indexOf(';');
            if (eq > 0) {
                cookies.put(raw.substring(0, eq), semi > eq ? raw.substring(eq + 1, semi) : raw.substring(eq + 1));
            }
        }
    }

    private static String cookieHeader(Map<String, String> cookies) {
        StringBuilder builder = new StringBuilder();
        cookies.forEach((name, value) -> {
            if (builder.length() > 0) {
                builder.append("; ");
            }
            builder.append(name).append('=').append(value);
        });
        return builder.toString();
    }

    private static String jsonField(String body, String field) {
        String needle = "\"" + field + "\":\"";
        int start = body.indexOf(needle);
        if (start < 0) {
            return "";
        }
        int from = start + needle.length();
        return body.substring(from, body.indexOf('"', from));
    }

    private static HttpHeaders headers(String cookie) {
        HttpHeaders headers = new HttpHeaders();
        if (cookie != null && !cookie.isBlank()) {
            headers.add(HttpHeaders.COOKIE, cookie);
        }
        return headers;
    }
}
