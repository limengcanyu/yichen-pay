package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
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

/**
 * 退款卡单的手动重放（ADR 0117）。
 *
 * <p>假渠道的退款是同步成功、无法自然造出 {@code PROCESSING} 卡单，因此用例直接用 SQL 落一张
 * 「阶段一已提交、渠道结果未知」的退款单——正是补偿任务与手动重放共同面对的那一状态。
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
class ConsoleRefundReplayIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final String MERCHANT_ID = "MRC-REFUND-REPLAY";
    private static final String OTHER_MERCHANT_ID = "MRC-REFUND-REPLAY-OTHER";
    private static final String MERCHANT_USER = "refundReplayUser";
    private static final String PASSWORD = "pass-123";
    private static final String ENDPOINT = "/api/console/refunds/";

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
        seedMerchant(MERCHANT_ID, "refund-replay", "退款重放商户");
        seedMerchant(OTHER_MERCHANT_ID, "refund-replay-other", "退款重放他商户");
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-REFUND-REPLAY")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("商户可对自己卡在 PROCESSING 的退款手动重放，成功后退款单与账本一同落地并留审计")
    void merchantReplaysStuckRefund() {
        String paymentId = paidPayment(MERCHANT_ID, 10_000);
        String refundId = insertProcessingRefund(paymentId, 4_000);

        Session merchant = login(MERCHANT_USER, PASSWORD);
        ResponseEntity<Map> response = postReplay(refundId, merchant);

        assertEquals(200, response.getStatusCode().value());
        assertEquals("SUCCEEDED", response.getBody().get("outcome"));
        assertEquals("SUCCEEDED", response.getBody().get("status"));
        assertEquals("PARTIALLY_REFUNDED", paymentStatus(paymentId));
        assertEquals(4_000, refundedMinor(paymentId), "重放成功必须把退款金额记到支付单上");
        assertEquals(
                1,
                count("SELECT COUNT(*) FROM journal_entry WHERE entry_no = :id", "JE-REFUND-" + refundId),
                "成功退款必须有且只有一张凭证");
        assertEquals(
                1,
                count("SELECT COUNT(*) FROM audit_log WHERE action = 'REFUND_REPLAY' AND target_id = :id", refundId));
    }

    @Test
    @DisplayName("重复重放同一退款单按已终态跳过，不产生第二张凭证")
    void replayIsIdempotent() {
        String paymentId = paidPayment(MERCHANT_ID, 10_000);
        String refundId = insertProcessingRefund(paymentId, 3_000);
        Session admin = login("admin", "admin-pass");

        assertEquals("SUCCEEDED", postReplay(refundId, admin).getBody().get("outcome"));

        ResponseEntity<Map> again = postReplay(refundId, admin);
        assertEquals(200, again.getStatusCode().value());
        assertEquals("SKIPPED", again.getBody().get("outcome"), "终态单重放应直接跳过");
        assertEquals("SUCCEEDED", again.getBody().get("status"));
        assertEquals(
                1,
                count("SELECT COUNT(*) FROM journal_entry WHERE entry_no = :id", "JE-REFUND-" + refundId),
                "不会因为多点一次就多记一笔");
        assertEquals(3_000, refundedMinor(paymentId));
    }

    @Test
    @DisplayName("商户重放别的商户的退款单按不存在处理，404 且那张单仍是处理中")
    void rejectsOtherMerchantRefund() {
        String otherPayment = paidPayment(OTHER_MERCHANT_ID, 10_000);
        String otherRefund = insertProcessingRefund(otherPayment, 2_000);
        Session merchant = login(MERCHANT_USER, PASSWORD);

        ResponseEntity<Map> response = postReplay(otherRefund, merchant);

        assertEquals(404, response.getStatusCode().value());
        assertEquals("PROCESSING", refundStatus(otherRefund));
        assertEquals(0, refundedMinor(otherPayment), "越权请求不得动那张单");
        assertEquals(
                0,
                count("SELECT COUNT(*) FROM audit_log WHERE action = 'REFUND_REPLAY' AND target_id = :id", otherRefund),
                "越权请求不应留下审计");
    }

    @Test
    @DisplayName("重放不存在的退款单返回 404")
    void rejectsMissingRefund() {
        Session admin = login("admin", "admin-pass");

        assertEquals(404, postReplay("RF-NOT-EXISTS", admin).getStatusCode().value());
    }

    @Test
    @DisplayName("未登录调用退款重放返回 401")
    void rejectsAnonymousReplay() {
        // 先取 CSRF，否则会被 CSRF 过滤器拦成 403
        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);

        HttpHeaders headers = headers(cookieHeader(cookies));
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", jsonField(csrf.getBody(), "token"));

        ResponseEntity<String> response = rest.exchange(
                ENDPOINT + "RF-ANY/replay", HttpMethod.POST, new HttpEntity<>("{}", headers), String.class);

        assertEquals(401, response.getStatusCode().value());
    }

    private String paidPayment(String merchantId, long amountMinor) {
        String id = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                merchantId, unique("M"), Money.ofMinor(amountMinor, CNY), "退款重放测试", unique("IDEM")));
        payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        assertEquals("SUCCEEDED", paymentStatus(id));
        return id;
    }

    /** 直接落一张「阶段一已提交、渠道结果未知」的退款单，并把支付单置为 REFUNDING。 */
    private String insertProcessingRefund(String paymentId, long amountMinor) {
        String refundId = "RF-PROCESSING-" + UUID.randomUUID();
        jdbc.sql("UPDATE payment_order SET status = 'REFUNDING', updated_at = now() WHERE id = :id")
                .param("id", paymentId)
                .update();
        jdbc.sql("INSERT INTO refund_order (id, payment_order_id, idempotency_key, amount_minor, currency,"
                        + " status, channel_refund_no, failure_reason, created_at, updated_at)"
                        + " VALUES (:id, :paymentId, :idem, :amount, 'CNY', 'PROCESSING', NULL, NULL, now(), now())")
                .param("id", refundId)
                .param("paymentId", paymentId)
                .param("idem", unique("RIDEM"))
                .param("amount", amountMinor)
                .update();
        return refundId;
    }

    private String paymentStatus(String paymentId) {
        return jdbc.sql("SELECT status FROM payment_order WHERE id = :id")
                .param("id", paymentId)
                .query(String.class)
                .single();
    }

    private String refundStatus(String refundId) {
        return jdbc.sql("SELECT status FROM refund_order WHERE id = :id")
                .param("id", refundId)
                .query(String.class)
                .single();
    }

    private long refundedMinor(String paymentId) {
        return jdbc.sql("SELECT refunded_minor FROM payment_order WHERE id = :id")
                .param("id", paymentId)
                .query(Long.class)
                .single();
    }

    private long count(String sql, String id) {
        return jdbc.sql(sql).param("id", id).query(Long.class).single();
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
    private ResponseEntity<Map> postReplay(String refundId, Session session) {
        HttpHeaders headers = headers(session.cookieHeader());
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        return (ResponseEntity<Map>) (ResponseEntity<?>) rest.exchange(
                ENDPOINT + refundId + "/replay", HttpMethod.POST, new HttpEntity<>("{}", headers), Map.class);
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
