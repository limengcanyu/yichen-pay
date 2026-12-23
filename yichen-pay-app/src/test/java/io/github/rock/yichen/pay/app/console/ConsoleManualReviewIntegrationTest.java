package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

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
 * 悬置单的人工结案（ADR 0119）。
 *
 * <p>两条跑道各覆盖一遍：退款卡单（{@code PROCESSING}）与普通支付悬置（{@code PAYING} 超窗口）。
 * 假渠道的退款同步成功、支付回调同步成功，所以卡单同样用 SQL 直插——与 {@code ConsoleRefundReplayIntegrationTest}
 * 的手法一致。</p>
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "yichen.webhook.enabled=false",
            "yichen.refund.recovery-initial-delay-ms=3600000",
            "yichen.payment.recover.after-hours=24",
            "yichen.payment.recover.window-days=7",
            "yichen.console.admin.username=admin",
            "yichen.console.admin.password=admin-pass"
        })
class ConsoleManualReviewIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final String MERCHANT_ID = "MRC-MANUAL-REVIEW";
    private static final String OTHER_MERCHANT_ID = "MRC-MANUAL-REVIEW-OTHER";
    private static final String MERCHANT_USER = "manualReviewUser";
    private static final String PASSWORD = "pass-123";
    private static final String PAYMENTS = "/api/console/payments/";
    private static final String REFUNDS = "/api/console/refunds/";
    private static final String REVIEWS = "/api/console/manual-reviews/";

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
        seedMerchant(MERCHANT_ID, "manual-review", "人工结案商户");
        seedMerchant(OTHER_MERCHANT_ID, "manual-review-other", "人工结案他商户");
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-MANUAL-REVIEW")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("商户给卡单退款标记结案：列表带出结论、未结案数归零、留审计，单据状态不动")
    void marksStuckRefundReviewed() {
        String paymentId = paidPayment(MERCHANT_ID, 10_000);
        String refundId = insertProcessingRefund(paymentId, 4_000);
        assertEquals(1, unreviewedRefunds(), "结案前应有一张未结案的卡单");

        Session merchant = login(MERCHANT_USER, PASSWORD);
        ResponseEntity<Map> marked =
                postMark(REFUNDS + refundId + "/manual-review", "CHANNEL_ABSENT", "渠道查无此笔", merchant);

        assertEquals(200, marked.getStatusCode().value());
        assertEquals("REFUND", marked.getBody().get("targetType"));
        assertEquals("CHANNEL_ABSENT", marked.getBody().get("conclusion"));
        assertEquals("PROCESSING", refundStatus(refundId), "结案不动单据状态");
        assertEquals(0, unreviewedRefunds(), "结案后这张单退出未结案口径");
        assertEquals(
                1,
                count(
                        "SELECT COUNT(*) FROM audit_log WHERE action = 'MANUAL_REVIEW_MARK' AND target_id = :id",
                        refundId));

        ResponseEntity<Map> list = get("/api/console/refunds?paymentId=" + paymentId, merchant);
        assertEquals(200, list.getStatusCode().value());
        List<Map<String, Object>> items =
                (List<Map<String, Object>>) list.getBody().get("items");
        assertEquals(1, items.size());
        Map<String, Object> review = (Map<String, Object>) items.get(0).get("manualReview");
        assertNotNull(review, "列表行必须带出结案标记，否则界面上看不出这张核过了");
        assertEquals("CHANNEL_ABSENT", review.get("conclusion"));
    }

    @Test
    @DisplayName("支付悬置标记结案后，悬置摘要的客观量不变、未结案量归零")
    void marksStalledPaymentReviewed() {
        // 8 天前：既超过 after-hours（24h），也超过 window-days（7d），才落进「已超窗口」的 parked
        String paymentId = insertStalledPayment(MERCHANT_ID, 24 * 8);
        Session admin = login("admin", "admin-pass");

        Map<String, Object> before = stalledSummary(admin);
        assertEquals(1, ((Number) before.get("parked")).intValue());
        assertEquals(1, ((Number) before.get("unreviewed")).intValue());

        ResponseEntity<Map> marked =
                postMark(PAYMENTS + paymentId + "/manual-review", "CHANNEL_CONFIRMED", "渠道已收，等对账", admin);
        assertEquals(200, marked.getStatusCode().value());

        Map<String, Object> after = stalledSummary(admin);
        assertEquals(1, ((Number) after.get("parked")).intValue(), "客观量不因结案而消失");
        assertEquals(0, ((Number) after.get("unreviewed")).intValue(), "未结案量才是「还要人处理几张」");
        assertEquals("PAYING", paymentStatus(paymentId), "结案不动单据状态");
    }

    @Test
    @DisplayName("已不在悬置状态的单据不能结案，重复结案返回 409")
    void rejectsNonStalledAndDuplicate() {
        String paymentId = paidPayment(MERCHANT_ID, 8_000);
        Session admin = login("admin", "admin-pass");

        assertEquals(
                409,
                postMark(PAYMENTS + paymentId + "/manual-review", "OTHER", "", admin)
                        .getStatusCode()
                        .value(),
                "已成功的单盖「已核对」没有意义");

        String stuckPayment = insertStalledPayment(MERCHANT_ID, 30);
        assertEquals(
                200,
                postMark(PAYMENTS + stuckPayment + "/manual-review", "OTHER", "", admin)
                        .getStatusCode()
                        .value());
        assertEquals(
                409,
                postMark(PAYMENTS + stuckPayment + "/manual-review", "OTHER", "", admin)
                        .getStatusCode()
                        .value(),
                "同一张单只能有一条生效结案");
    }

    @Test
    @DisplayName("撤销让这张单重回未结案口径，再撤销返回 409，两次动作都留审计")
    void revokeRestoresUnreviewed() {
        String paymentId = paidPayment(MERCHANT_ID, 10_000);
        String refundId = insertProcessingRefund(paymentId, 3_000);
        Session admin = login("admin", "admin-pass");

        Map<String, Object> marked = postMark(REFUNDS + refundId + "/manual-review", "MANUAL_SETTLED", "线下已退", admin)
                .getBody();
        String reviewId = (String) marked.get("id");
        assertEquals(0, unreviewedRefunds());

        ResponseEntity<Map> revoked = postRevoke(reviewId, "核错了，重新再看", admin);
        assertEquals(200, revoked.getStatusCode().value());
        assertEquals(1, unreviewedRefunds(), "撤销后这张单必须重新被催");
        assertEquals("PROCESSING", refundStatus(refundId));

        assertEquals(409, postRevoke(reviewId, "再撤一次", admin).getStatusCode().value(), "已撤销的标记不能再撤");
        assertEquals(
                2,
                count(
                        "SELECT COUNT(*) FROM audit_log WHERE action IN ('MANUAL_REVIEW_MARK',"
                                + " 'MANUAL_REVIEW_REVOKE') AND target_id = :id",
                        refundId),
                "结案与撤销各留一条审计");
        assertEquals(
                "核错了，重新再看",
                jdbc.sql("SELECT revoke_reason FROM manual_review WHERE id = :id")
                        .param("id", Long.parseLong(reviewId))
                        .query(String.class)
                        .single(),
                "撤销原因要落到台账上");
    }

    @Test
    @DisplayName("结案需求结论合法、备注不超 512 字")
    void rejectsBadConclusionAndLongNote() {
        String paymentId = insertStalledPayment(MERCHANT_ID, 30);
        Session admin = login("admin", "admin-pass");

        assertEquals(
                400,
                postMark(PAYMENTS + paymentId + "/manual-review", "NOT_A_CONCLUSION", "", admin)
                        .getStatusCode()
                        .value());
        assertEquals(
                400,
                postMark(PAYMENTS + paymentId + "/manual-review", "OTHER", "x".repeat(513), admin)
                        .getStatusCode()
                        .value());
        assertEquals(1, unreviewedPayments(), "被拒的请求不得落标记");
    }

    @Test
    @DisplayName("商户给别的商户的单结案返回 404 且不落标记；未登录返回 401")
    void rejectsOtherMerchantAndAnonymous() {
        String otherPayment = paidPayment(OTHER_MERCHANT_ID, 10_000);
        String otherRefund = insertProcessingRefund(otherPayment, 2_000);
        Session merchant = login(MERCHANT_USER, PASSWORD);

        assertEquals(
                404,
                postMark(REFUNDS + otherRefund + "/manual-review", "OTHER", "", merchant)
                        .getStatusCode()
                        .value());
        assertEquals(0, count("SELECT COUNT(*) FROM manual_review WHERE target_id = :id", otherRefund), "越权请求不得落标记");
        assertNull(reviewsOn(otherRefund));

        // 先取 CSRF，否则会被 CSRF 过滤器拦成 403
        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        headers.add("X-XSRF-TOKEN", jsonField(csrf.getBody(), "token"));

        ResponseEntity<String> anonymous = rest.exchange(
                PAYMENTS + otherPayment + "/manual-review",
                HttpMethod.POST,
                new HttpEntity<>("{\"conclusion\":\"OTHER\"}", headers),
                String.class);
        assertEquals(401, anonymous.getStatusCode().value());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> stalledSummary(Session session) {
        return get(PAYMENTS + "stalled/summary", session).getBody();
    }

    private String paidPayment(String merchantId, long amountMinor) {
        String id = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                merchantId, unique("M"), Money.ofMinor(amountMinor, CNY), "人工结案测试", unique("IDEM")));
        payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        assertEquals("SUCCEEDED", paymentStatus(id));
        return id;
    }

    /** 落一张「阶段一已提交、渠道结果未知」的退款单，并把支付单置为 REFUNDING。 */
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

    /** 落一张安静 {@code hoursAgo} 小时的普通支付悬置单（渠道已受理、无账单）。 */
    private String insertStalledPayment(String merchantId, int hoursAgo) {
        String orderNo = "PO-STALLED-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,"
                        + " amount_minor, currency, status, provider, channel_trade_no,"
                        + " refunded_minor, failure_reason, created_at, updated_at, invoice_id)"
                        + " VALUES (:id, :merchantId, :orderNo, :idem, 19900, 'CNY', 'PAYING', 'fake', NULL,"
                        + " 0, NULL, now(), now() - interval '" + hoursAgo + " hours', NULL)")
                .param("id", orderNo)
                .param("merchantId", merchantId)
                .param("orderNo", orderNo)
                .param("idem", "IDEM-" + UUID.randomUUID())
                .update();
        return orderNo;
    }

    private long unreviewedRefunds() {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM refund_order ro
                        WHERE ro.status = 'PROCESSING'
                          AND NOT EXISTS (SELECT 1 FROM manual_review mr
                                          WHERE mr.target_type = 'REFUND' AND mr.target_id = ro.id
                                            AND mr.revoked_at IS NULL)
                        """)
                .query(Long.class)
                .single();
    }

    private long unreviewedPayments() {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM payment_order po
                        WHERE po.status = 'PAYING' AND po.invoice_id IS NULL
                          AND NOT EXISTS (SELECT 1 FROM manual_review mr
                                          WHERE mr.target_type = 'PAYMENT' AND mr.target_id = po.id
                                            AND mr.revoked_at IS NULL)
                        """)
                .query(Long.class)
                .single();
    }

    private String reviewsOn(String targetId) {
        return jdbc.sql("SELECT conclusion FROM manual_review WHERE target_id = :id AND revoked_at IS NULL")
                .param("id", targetId)
                .query(String.class)
                .optional()
                .orElse(null);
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
    private ResponseEntity<Map> postMark(String url, String conclusion, String note, Session session) {
        HttpHeaders headers = headers(session.cookieHeader());
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        String body = "{\"conclusion\":\"" + conclusion + "\",\"note\":\"" + note + "\"}";
        return (ResponseEntity<Map>)
                (ResponseEntity<?>) rest.exchange(url, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
    }

    @SuppressWarnings("unchecked")
    private ResponseEntity<Map> postRevoke(String reviewId, String reason, Session session) {
        HttpHeaders headers = headers(session.cookieHeader());
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        return (ResponseEntity<Map>) (ResponseEntity<?>) rest.exchange(
                REVIEWS + reviewId + "/revoke",
                HttpMethod.POST,
                new HttpEntity<>("{\"reason\":\"" + reason + "\"}", headers),
                Map.class);
    }

    @SuppressWarnings("unchecked")
    private ResponseEntity<Map> get(String url, Session session) {
        return (ResponseEntity<Map>) (ResponseEntity<?>)
                rest.exchange(url, HttpMethod.GET, new HttpEntity<>(headers(session.cookieHeader())), Map.class);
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
        int start = body.indexOf('"', idx + needle.length()) + 1;
        int end = body.indexOf('"', start);
        return start > 0 && end > start ? body.substring(start, end) : null;
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    private record Session(int status, String cookieHeader, String csrfToken) {}
}
