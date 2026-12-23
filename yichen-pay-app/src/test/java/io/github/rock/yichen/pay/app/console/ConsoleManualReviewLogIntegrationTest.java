package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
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
 * 人工结案台账（ADR 0120）。
 *
 * <p>台账按**结案记录**组织，一行把「人的判断」与「单据现状」并排给出：{@code stillStuck} 由服务端按
 * 单据状态算（支付 {@code PAYING}、退款 {@code PROCESSING}），汇总的 {@code activeStuck} /
 * {@code activeSettled} 回答「结案到底有没有用」。造单手法与 {@link ConsoleManualReviewIntegrationTest}
 * 一致：卡单与悬置单都 SQL 直插。</p>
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
class ConsoleManualReviewLogIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final String MERCHANT_ID = "MRC-REVIEW-LOG";
    private static final String OTHER_MERCHANT_ID = "MRC-REVIEW-LOG-OTHER";
    private static final String MERCHANT_USER = "reviewLogUser";
    private static final String OTHER_USER = "reviewLogOtherUser";
    private static final String PASSWORD = "pass-123";
    private static final String PAYMENTS = "/api/console/payments/";
    private static final String REFUNDS = "/api/console/refunds/";
    private static final String LOG = "/api/console/manual-reviews";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void seed() {
        seedMerchant(MERCHANT_ID, "review-log", "结案台账商户");
        seedMerchant(OTHER_MERCHANT_ID, "review-log-other", "结案台账他商户");
        seedUser("USR-REVIEW-LOG", MERCHANT_ID, MERCHANT_USER);
        seedUser("USR-REVIEW-LOG-OTHER", OTHER_MERCHANT_ID, OTHER_USER);
        // 台账不受单据时间影响，但测试反复跑会累积历史行；清掉本类两个商户的结案记录保证计数可重复
        jdbc.sql(
                        """
                        DELETE FROM manual_review mr
                        WHERE mr.target_id IN (SELECT po.id FROM payment_order po
                                               WHERE po.merchant_id IN (:a, :b))
                           OR mr.target_id IN (SELECT ro.id FROM refund_order ro
                                               JOIN payment_order po ON po.id = ro.payment_order_id
                                               WHERE po.merchant_id IN (:a, :b))
                        """)
                .param("a", MERCHANT_ID)
                .param("b", OTHER_MERCHANT_ID)
                .update();
    }

    @Test
    @DisplayName("台账一行带出结案本体与单据现状，按结案时间倒序")
    void listsRecordsWithOrderState() {
        String paymentId = insertStalledPayment(MERCHANT_ID, 30);
        String refundId = insertProcessingRefund(insertPaidPayment(MERCHANT_ID, 10_000), 4_500);
        Session admin = login("admin", "admin-pass");
        postMark(PAYMENTS + paymentId + "/manual-review", "CHANNEL_CONFIRMED", "渠道已收，等对账", admin);
        postMark(REFUNDS + refundId + "/manual-review", "CHANNEL_ABSENT", "渠道查无此笔", admin);

        ResponseEntity<Map> response = get(LOG, admin);
        assertEquals(200, response.getStatusCode().value());
        assertEquals(2, ((Number) response.getBody().get("total")).intValue());
        List<Map<String, Object>> items = items(response);

        Map<String, Object> newest = items.get(0);
        assertEquals("REFUND", newest.get("targetType"), "先结的退款在最后结，倒序排最前");
        assertEquals(refundId, newest.get("targetId"));
        assertEquals("CHANNEL_ABSENT", newest.get("conclusion"));
        assertEquals("渠道查无此笔", newest.get("note"));
        assertEquals("admin", newest.get("actor"));
        assertEquals("PROCESSING", newest.get("orderStatus"));
        assertEquals(Boolean.TRUE, newest.get("stillStuck"), "退款单还在 PROCESSING，就还是悬置");
        assertEquals(4_500, ((Number) newest.get("amountMinor")).intValue());
        assertEquals("CNY", newest.get("currency"));
        assertEquals(MERCHANT_ID, newest.get("merchantId"), "退款行的商户沿支付单归属");
        assertEquals(Boolean.FALSE, newest.get("revoked"));
        assertEquals(Boolean.TRUE, newest.get("stopsRetry"), "CHANNEL_ABSENT 是终局结论，单据退出自动重放（ADR 0121）");

        Map<String, Object> older = items.get(1);
        assertEquals("PAYMENT", older.get("targetType"));
        assertEquals(paymentId, older.get("targetId"));
        assertEquals("PAYING", older.get("orderStatus"));
        assertEquals(Boolean.TRUE, older.get("stillStuck"));
        assertEquals(Boolean.FALSE, older.get("stopsRetry"), "CHANNEL_CONFIRMED 保留重放，等本地收敛");
    }

    @Test
    @DisplayName("按结案状态、类型与结论过滤；非法状态词当不筛，日期区间按闭开")
    void filtersByStatusTypeAndConclusion() {
        String paymentId = insertStalledPayment(MERCHANT_ID, 30);
        String refundId = insertProcessingRefund(insertPaidPayment(MERCHANT_ID, 10_000), 2_000);
        Session admin = login("admin", "admin-pass");
        Map<String, Object> marked = postMark(PAYMENTS + paymentId + "/manual-review", "CHANNEL_ABSENT", "", admin)
                .getBody();
        postMark(REFUNDS + refundId + "/manual-review", "MANUAL_SETTLED", "线下已退", admin);
        postRevoke((String) marked.get("id"), "核错了", admin);

        assertEquals(1, total(LOG + "?status=ACTIVE", admin), "两条结案里有一条被撤销了");
        assertEquals(1, total(LOG + "?status=REVOKED", admin));
        assertEquals(1, total(LOG + "?targetType=REFUND", admin));
        assertEquals(1, total(LOG + "?conclusion=MANUAL_SETTLED", admin));
        assertEquals(2, total(LOG + "?status=BOGUS", admin), "拼错状态词按不筛处理，不整页 400");

        String tomorrow = Instant.now().plus(1, ChronoUnit.DAYS).toString();
        assertEquals(0, total(LOG + "?from=" + tomorrow, admin), "from 之后的记录才要");
        assertEquals(2, total(LOG + "?to=" + tomorrow, admin), "to 是开区间，明天之前全在");

        Map<String, Object> revoked = items(get(LOG + "?status=REVOKED", admin)).get(0);
        assertEquals(Boolean.TRUE, revoked.get("revoked"));
        assertEquals("核错了", revoked.get("revokeReason"));
        assertEquals("admin", revoked.get("revokedBy"));
        assertEquals(Boolean.FALSE, revoked.get("stopsRetry"), "撤销后同一行不再显示「已停自动重放」");
    }

    @Test
    @DisplayName("汇总区分「结案了但仍悬置」与「结案后已收敛」")
    void overviewSeparatesStuckFromSettled() {
        String stuckPayment = insertStalledPayment(MERCHANT_ID, 30);
        String stuckRefund = insertProcessingRefund(insertPaidPayment(MERCHANT_ID, 10_000), 1_000);
        String settledPayment = insertStalledPayment(MERCHANT_ID, 30);
        String revokedPayment = insertStalledPayment(MERCHANT_ID, 30);
        Session admin = login("admin", "admin-pass");

        postMark(PAYMENTS + stuckPayment + "/manual-review", "CHANNEL_CONFIRMED", "", admin);
        postMark(REFUNDS + stuckRefund + "/manual-review", "OTHER", "", admin);
        postMark(PAYMENTS + settledPayment + "/manual-review", "CHANNEL_CONFIRMED", "", admin);
        Map<String, Object> revokedMark = postMark(PAYMENTS + revokedPayment + "/manual-review", "OTHER", "", admin)
                .getBody();
        // 渠道后来自己回调成功：结案记录不动，单据走出悬置 —— 这是「结案兑现」
        jdbc.sql("UPDATE payment_order SET status = 'SUCCEEDED', updated_at = now() WHERE id = :id")
                .param("id", settledPayment)
                .update();
        postRevoke((String) revokedMark.get("id"), "核错了", admin);

        Map<String, Object> summary = get(LOG + "/summary", admin).getBody();
        assertEquals(3, ((Number) summary.get("active")).intValue());
        assertEquals(1, ((Number) summary.get("revoked")).intValue());
        assertEquals(2, ((Number) summary.get("activeStuck")).intValue(), "支付悬置与退款卡单都还没收敛");
        assertEquals(1, ((Number) summary.get("activeSettled")).intValue(), "回调成功的这张结案兑现了");
    }

    @Test
    @DisplayName("商户只看本商户的台账，管理员可按商户收窄；未登录 401")
    void scopesByMerchant() {
        String ownPayment = insertStalledPayment(MERCHANT_ID, 30);
        String otherPayment = insertStalledPayment(OTHER_MERCHANT_ID, 30);
        Session admin = login("admin", "admin-pass");
        postMark(PAYMENTS + ownPayment + "/manual-review", "OTHER", "", admin);
        postMark(PAYMENTS + otherPayment + "/manual-review", "OTHER", "", admin);

        assertEquals(2, total(LOG, admin), "管理员默认看全平台");
        assertEquals(1, total(LOG + "?merchantId=" + MERCHANT_ID, admin));
        assertEquals(1, total(LOG + "?merchantId=" + OTHER_MERCHANT_ID, admin));

        Session merchant = login(MERCHANT_USER, PASSWORD);
        assertEquals(1, total(LOG, merchant), "商户只看本商户");
        assertEquals(1, total(LOG + "?merchantId=" + OTHER_MERCHANT_ID, merchant), "商户传别商户无效，仍限本商户");

        Map<String, Object> otherSummary =
                get(LOG + "/summary?merchantId=" + MERCHANT_ID, otherLogin()).getBody();
        assertEquals(1, ((Number) otherSummary.get("active")).intValue(), "他商户的汇总只数自己的");

        ResponseEntity<String> anonymous = rest.getForEntity(LOG, String.class);
        assertEquals(401, anonymous.getStatusCode().value());
    }

    private Session otherLogin() {
        return login(OTHER_USER, PASSWORD);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> items(ResponseEntity<Map> response) {
        assertEquals(200, response.getStatusCode().value());
        return (List<Map<String, Object>>) response.getBody().get("items");
    }

    private int total(String url, Session session) {
        ResponseEntity<Map> response = get(url, session);
        assertEquals(200, response.getStatusCode().value());
        return ((Number) response.getBody().get("total")).intValue();
    }

    private String insertStalledPayment(String merchantId, int hoursAgo) {
        String orderNo = "PO-REVIEW-" + UUID.randomUUID();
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

    /** 落一张已成功的渠道直连支付单（不走假渠道），只作为退款单的父单。 */
    private String insertPaidPayment(String merchantId, long amountMinor) {
        String orderNo = "PO-REVIEW-PAID-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,"
                        + " amount_minor, currency, status, provider, channel_trade_no,"
                        + " refunded_minor, failure_reason, created_at, updated_at, invoice_id)"
                        + " VALUES (:id, :merchantId, :orderNo, :idem, :amount, 'CNY', 'SUCCEEDED', 'fake', :tradeNo,"
                        + " 0, NULL, now(), now(), NULL)")
                .param("id", orderNo)
                .param("merchantId", merchantId)
                .param("orderNo", orderNo)
                .param("idem", "IDEM-" + UUID.randomUUID())
                .param("amount", amountMinor)
                .param("tradeNo", "CH-" + UUID.randomUUID())
                .update();
        return orderNo;
    }

    private String insertProcessingRefund(String paymentId, long amountMinor) {
        String refundId = "RF-REVIEW-" + UUID.randomUUID();
        jdbc.sql("UPDATE payment_order SET status = 'REFUNDING', updated_at = now() WHERE id = :id")
                .param("id", paymentId)
                .update();
        jdbc.sql("INSERT INTO refund_order (id, payment_order_id, idempotency_key, amount_minor, currency,"
                        + " status, channel_refund_no, failure_reason, created_at, updated_at)"
                        + " VALUES (:id, :paymentId, :idem, :amount, 'CNY', 'PROCESSING', NULL, NULL, now(), now())")
                .param("id", refundId)
                .param("paymentId", paymentId)
                .param("idem", "RIDEM-" + UUID.randomUUID())
                .param("amount", amountMinor)
                .update();
        return refundId;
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

    private void seedUser(String id, String merchantId, String username) {
        jdbc.sql(
                        """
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
                LOG + "/" + reviewId + "/revoke",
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

    private record Session(int status, String cookieHeader, String csrfToken) {}
}
