package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.app.PaymentApplicationService.CreatePaymentCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.CreateSubscriptionCommand;
import io.github.rock.yichen.pay.app.billing.SubscriptionApplicationService.IssueInvoiceCommand;
import io.github.rock.yichen.pay.app.gateway.FakePaymentGateway;
import io.github.rock.yichen.pay.core.money.Money;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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

/**
 * 悬置支付单的控制台可见面与手动回查（ADR 0113）。
 *
 * <p>悬置的定义与 {@code PaymentRecoverJob} 的候选查询逐字一致：普通支付、渠道已受理、安静超过阈值。
 * 用例里用 SQL 直接把 {@code updated_at} 推到不同时间点，构造「窗口内」「超窗口」「刚创建」三种状态。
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
class ConsolePaymentRecoverIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String MERCHANT_ID = "MRC-STALLED";
    private static final String OTHER_MERCHANT_ID = "MRC-STALLED-OTHER";
    private static final String MERCHANT_USER = "stalledUser";
    private static final String PASSWORD = "pass-123";
    private static final String LIST = "/api/console/payments";
    private static final String SUMMARY = "/api/console/payments/stalled/summary";

    /** 25 小时前：已过默认 24 小时安静期，仍在 7 天窗口内。 */
    private static final String WITHIN_WINDOW = "now() - interval '25 hours'";

    /** 8 天前：超出 7 天回查窗口。 */
    private static final String BEYOND_WINDOW = "now() - interval '8 days'";

    private static final String TOO_FRESH = "now() - interval '1 hour'";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PaymentApplicationService payments;

    @Autowired
    private FakePaymentGateway fake;

    @Autowired
    private SubscriptionApplicationService subscriptions;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void seed() {
        seedMerchant(MERCHANT_ID, "stalled", "悬置商户");
        seedMerchant(OTHER_MERCHANT_ID, "stalled-other", "悬置他商户");
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-STALLED")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("摘要把窗口内与超窗口分开计数，刚创建、已收口与账单关联的单都不算")
    void summarySplitsWindowAndParked() {
        insertStalled(MERCHANT_ID, WITHIN_WINDOW, "PAYING");
        insertStalled(MERCHANT_ID, BEYOND_WINDOW, "PAYING");
        // 以下三单都不该计入：还没安静够、已有结果、或者是订阅扣款单（归扣款收口）
        insertStalled(MERCHANT_ID, TOO_FRESH, "PAYING");
        insertStalled(MERCHANT_ID, BEYOND_WINDOW, "SUCCEEDED");
        insertBilled(MERCHANT_ID, WITHIN_WINDOW);

        Map<String, Object> view = getJson(SUMMARY, login("admin", "admin-pass").cookieHeader());

        assertEquals(1, num(view.get("withinWindow")), "只有 25 小时那张算窗口内");
        assertEquals(1, num(view.get("parked")), "8 天前那张应计入超窗口");
        assertEquals(24, num(view.get("afterHours")), "阈值必须回带，界面才好解释口径");
        assertEquals(7, num(view.get("windowDays")));
        assertNotNull(view.get("stalledBefore"));
    }

    @Test
    @DisplayName("stalled=true 只返回悬置单，刚创建、已收口与账单关联的都不出现")
    void listsOnlyStalled() {
        String within = insertStalled(MERCHANT_ID, WITHIN_WINDOW, "PAYING");
        String beyond = insertStalled(MERCHANT_ID, BEYOND_WINDOW, "PAYING");
        insertStalled(MERCHANT_ID, TOO_FRESH, "PAYING");
        insertStalled(MERCHANT_ID, WITHIN_WINDOW, "SUCCEEDED");
        insertBilled(MERCHANT_ID, WITHIN_WINDOW);

        Map<String, Object> page =
                getJson(LIST + "?stalled=true", login("admin", "admin-pass").cookieHeader());

        assertEquals(2, num(page.get("total")));
        List<String> ids =
                items(page).stream().map(row -> (String) row.get("id")).toList();
        assertTrue(ids.containsAll(List.of(within, beyond)), "窗口内与超窗口都在列表里，只是摘要分开算: " + ids);
    }

    @Test
    @DisplayName("手动回查把渠道已成功的悬置单收口，并写一条审计")
    void recoversStalledPayment() {
        String orderNo = newPayment(MERCHANT_ID);
        age(orderNo, WITHIN_WINDOW);
        fake.verifyAndParseNotification("orderNo=" + orderNo + "&status=SUCCEEDED", Map.of());

        ResponseEntity<Map> response = postJson(LIST + "/" + orderNo + "/recover", login("admin", "admin-pass"));

        assertEquals(200, response.getStatusCode().value());
        assertEquals("SUCCEEDED", response.getBody().get("outcome"));
        assertEquals("SUCCEEDED", response.getBody().get("status"));
        assertEquals("SUCCEEDED", payments.queryPayment(orderNo).status());
        assertEquals(
                1,
                count("SELECT COUNT(*) FROM audit_log WHERE action = 'PAYMENT_RECOVER' AND target_id = :id", orderNo),
                "手动回查必须留痕");
    }

    @Test
    @DisplayName("渠道侧查不到记录时回查不改状态，单据仍是支付中")
    void keepsUnknownWhenChannelHasNoRecord() {
        String orderNo = insertStalled(MERCHANT_ID, WITHIN_WINDOW, "PAYING");

        ResponseEntity<Map> response = postJson(LIST + "/" + orderNo + "/recover", login("admin", "admin-pass"));

        assertEquals(200, response.getStatusCode().value());
        assertEquals("STILL_UNKNOWN", response.getBody().get("outcome"));
        assertEquals("PAYING", response.getBody().get("status"));
        assertEquals("PAYING", payments.queryPayment(orderNo).status());
    }

    @Test
    @DisplayName("商户用户回查别人的单按不存在处理，404 且不动那笔单")
    void rejectsOtherMerchantPayment() {
        String otherOrder = insertStalled(OTHER_MERCHANT_ID, WITHIN_WINDOW, "PAYING");

        ResponseEntity<Map> response = postJson(LIST + "/" + otherOrder + "/recover", login(MERCHANT_USER, PASSWORD));

        assertEquals(404, response.getStatusCode().value());
        assertEquals("PAYING", payments.queryPayment(otherOrder).status());
        assertEquals(
                0,
                count(
                        "SELECT COUNT(*) FROM audit_log WHERE action = 'PAYMENT_RECOVER' AND target_id = :id",
                        otherOrder),
                "越权请求不应留下审计");
    }

    @Test
    @DisplayName("未登录读取摘要返回 401")
    void rejectsAnonymous() {
        assertEquals(401, get(SUMMARY, null).getStatusCode().value());
    }

    /** 走真实创建链路建一张普通支付单（假渠道受理后落在 {@code PAYING}）。 */
    private String newPayment(String merchantId) {
        String orderNo = payments.createPayment(
                new CreatePaymentCommand(
                        merchantId,
                        "MO-" + UUID.randomUUID(),
                        Money.ofMinor(19900, Currency.getInstance("CNY")),
                        "悬置回查测试",
                        "IDEM-" + UUID.randomUUID()),
                null);
        assertEquals("PAYING", payments.queryPayment(orderNo).status());
        return orderNo;
    }

    /** 直接落一张历史普通支付单：假渠道侧没有记录，回查必然仍未知。 */
    private String insertStalled(String merchantId, String updatedAtSql, String status) {
        String orderNo = "PO-STALLED-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,"
                        + " amount_minor, currency, status, provider, channel_trade_no,"
                        + " refunded_minor, failure_reason, created_at, updated_at, invoice_id)"
                        + " VALUES (:id, :merchantId, :orderNo, :idem, 19900, 'CNY', :status, 'fake', NULL,"
                        + " 0, NULL, now(), " + updatedAtSql + ", NULL)")
                .param("id", orderNo)
                .param("merchantId", merchantId)
                .param("orderNo", orderNo)
                .param("idem", "IDEM-" + UUID.randomUUID())
                .param("status", status)
                .update();
        return orderNo;
    }

    /** 账单关联的扣款单：归扣款收口，不该出现在悬置视图里（ADR 0112 的互斥条件）。 */
    private String insertBilled(String merchantId, String updatedAtSql) {
        String subscriptionId = subscriptions.createSubscription(new CreateSubscriptionCommand(
                "C-" + UUID.randomUUID(),
                "PRO",
                19900,
                "CNY",
                Instant.now().minus(10, ChronoUnit.DAYS),
                Instant.now().plus(20, ChronoUnit.DAYS),
                Instant.now().plus(5, ChronoUnit.DAYS)));
        String invoiceId = subscriptions.issueInvoice(
                subscriptionId, new IssueInvoiceCommand(Instant.now().minus(2, ChronoUnit.DAYS)));

        String orderNo = "PO-BILLED-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,"
                        + " amount_minor, currency, status, provider, channel_trade_no,"
                        + " refunded_minor, failure_reason, created_at, updated_at, invoice_id)"
                        + " VALUES (:id, :merchantId, :orderNo, :idem, 19900, 'CNY', 'PAYING', 'fake', NULL,"
                        + " 0, NULL, now(), " + updatedAtSql + ", :invoiceId)")
                .param("id", orderNo)
                .param("merchantId", merchantId)
                .param("orderNo", orderNo)
                .param("idem", "PAY-" + invoiceId + "-A1")
                .param("invoiceId", invoiceId)
                .update();
        return orderNo;
    }

    private void age(String orderNo, String updatedAtSql) {
        jdbc.sql("UPDATE payment_order SET updated_at = " + updatedAtSql + " WHERE id = :id")
                .param("id", orderNo)
                .update();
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

    private long count(String sql, String value) {
        return jdbc.sql(sql).param("id", value).query(Long.class).single();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(Map<String, Object> page) {
        return (List<Map<String, Object>>) page.get("items");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getJson(String path, String cookie) {
        ResponseEntity<Map> response =
                rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value(), "读取应成功: " + path);
        assertNotNull(response.getBody());
        return response.getBody();
    }

    private ResponseEntity<String> get(String path, String cookie) {
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(cookie)), String.class);
    }

    @SuppressWarnings("unchecked")
    private ResponseEntity<Map> postJson(String path, Session session) {
        HttpHeaders headers = headers(session.cookieHeader());
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        return (ResponseEntity<Map>)
                (ResponseEntity<?>) rest.exchange(path, HttpMethod.POST, new HttpEntity<>("{}", headers), Map.class);
    }

    private static HttpHeaders headers(String cookie) {
        HttpHeaders headers = new HttpHeaders();
        if (cookie != null && !cookie.isBlank()) {
            headers.add(HttpHeaders.COOKIE, cookie);
        }
        return headers;
    }

    private static long num(Object value) {
        return ((Number) value).longValue();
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
        return new Session(cookieHeader(cookies), csrfToken(cookies));
    }

    /** 登录后的写操作要带 CSRF：会话里的 `XSRF-TOKEN` cookie 就是请求头的值。 */
    private static String csrfToken(Map<String, String> cookies) {
        String token = cookies.get("XSRF-TOKEN");
        return token == null ? "" : token;
    }

    private static String jsonField(String body, String field) {
        String marker = "\"" + field + "\":\"";
        int start = body.indexOf(marker);
        assertTrue(start >= 0, "响应缺少字段 " + field + ": " + body);
        int from = start + marker.length();
        return body.substring(from, body.indexOf('"', from));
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

    private record Session(String cookieHeader, String csrfToken) {}
}
