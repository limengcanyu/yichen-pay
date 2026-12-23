package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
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
 * 线下已结的补账凭证（ADR 0123）。
 *
 * <p>补账的约束比结案紧：只给 {@code MANUAL_SETTLED}、金额科目方向照抄单据、账上已有凭证就不补、
 * 只给平台管理员。这里逐条钉住这些前置条件，并验证凭证结构本身（两条分录借贷平衡）。</p>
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
class ManualLedgerEntryIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String MERCHANT_ID = "MRC-MANUAL-ENTRY";
    private static final String MERCHANT_USER = "manualEntryUser";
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
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, 'manual-entry', '补账商户', 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", MERCHANT_ID)
                .update();
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES ('USR-MANUAL-ENTRY', :merchantId, :username, :hash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("hash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("线下已结的支付单补账：JE-MANUAL- 凭证两条分录借贷平衡，缺口随之消失")
    void postsManualEntryAndClosesGap() {
        String paymentId = insertStalledPayment(19_900);
        Session admin = login("admin", "admin-pass");
        String reviewId = markSettled(PAYMENTS + paymentId + "/manual-review", "线下已打款", admin);
        assertEquals(1, unbooked(admin), "补账前是缺口");

        ResponseEntity<Map> response = postLedgerEntry(reviewId, admin);
        assertEquals(200, response.getStatusCode().value());
        Map<String, Object> body = response.getBody();
        assertEquals("JE-MANUAL-" + paymentId, body.get("entryNo"), "独立前缀，与自动记账分开");
        assertEquals("PAYMENT", body.get("targetType"));
        assertEquals(19_900, ((Number) body.get("amountMinor")).intValue(), "金额照抄单据");
        assertEquals("CNY", body.get("currency"));
        assertEquals(MERCHANT_ID, body.get("merchantId"));

        assertEquals(1, entryCount("JE-MANUAL-" + paymentId));
        assertEquals(2, lineCount("JE-MANUAL-" + paymentId), "一借一贷");
        assertEquals(
                minorOf("JE-MANUAL-" + paymentId, "1101", "DEBIT"),
                minorOf("JE-MANUAL-" + paymentId, "2201", "CREDIT"),
                "借 1101 / 贷 2201，与自动记账同科目同方向");
        assertEquals(19_900, minorOf("JE-MANUAL-" + paymentId, "1101", "DEBIT").intValue());

        assertEquals(0, unbooked(admin), "补账后不再是缺口");
        assertTrue(items(get(LOG + "?unbooked=true", admin)).isEmpty());
        Map<String, Object> listed = items(get(LOG, admin)).get(0);
        assertEquals(Boolean.TRUE, listed.get("hasLedgerEntry"));
        assertEquals(0, ((Number) get(LOG + "/summary", admin).getBody().get("settledUnbooked")).intValue());
        assertEquals(1, auditCount("MANUAL_ENTRY_POST", "JE-MANUAL-" + paymentId), "补账要留痕");
    }

    @Test
    @DisplayName("退款单补账方向相反，且重复补账 409、账上仍只有一张凭证")
    void refundEntryIsReverseAndDuplicateIsRejected() {
        String refundId = insertProcessingRefund(insertPaidPayment(10_000), 4_500);
        Session admin = login("admin", "admin-pass");
        String reviewId = markSettled(REFUNDS + refundId + "/manual-review", "线下已退", admin);

        assertEquals(200, postLedgerEntry(reviewId, admin).getStatusCode().value());
        assertEquals(
                minorOf("JE-MANUAL-" + refundId, "2201", "DEBIT"),
                minorOf("JE-MANUAL-" + refundId, "1101", "CREDIT"),
                "退款是借 2201 / 贷 1101，与支付方向相反");
        assertEquals(4_500, minorOf("JE-MANUAL-" + refundId, "2201", "DEBIT").intValue());

        assertEquals(409, postLedgerEntry(reviewId, admin).getStatusCode().value());
        assertEquals(1, entryCount("JE-MANUAL-" + refundId), "重复提交不会写出第二张凭证");
    }

    @Test
    @DisplayName("渠道无此笔的结案不能补账；撤销后的结案也不能补账")
    void rejectsAbsentAndRevoked() {
        String absentPayment = insertStalledPayment(1_000);
        String revokedPayment = insertStalledPayment(2_000);
        Session admin = login("admin", "admin-pass");
        String absentReview = mark(PAYMENTS + absentPayment + "/manual-review", "CHANNEL_ABSENT", "渠道查无此笔", admin);
        String revokedReview = markSettled(PAYMENTS + revokedPayment + "/manual-review", "补完又觉得不对", admin);
        assertEquals(
                200, postRevoke(revokedReview, "核错了", admin).getStatusCode().value());

        assertEquals(409, postLedgerEntry(absentReview, admin).getStatusCode().value(), "渠道无此笔不该补账");
        assertEquals(409, postLedgerEntry(revokedReview, admin).getStatusCode().value(), "撤销后不该补账");

        assertEquals(0, entryCount("JE-MANUAL-" + absentPayment));
        assertEquals(0, entryCount("JE-MANUAL-" + revokedPayment));
    }

    @Test
    @DisplayName("渠道回调已经自动记账的单不能再补，否则就是重复记账")
    void rejectsWhenAutoEntryExists() {
        String paymentId = insertStalledPayment(19_900);
        Session admin = login("admin", "admin-pass");
        String reviewId = markSettled(PAYMENTS + paymentId + "/manual-review", "线下已打款", admin);
        // 渠道后来回调成功：自动记账写了 JE-PAY-<单号>
        insertEntry("JE-PAY-" + paymentId, 19_900);

        assertEquals(409, postLedgerEntry(reviewId, admin).getStatusCode().value());
        assertEquals(0, entryCount("JE-MANUAL-" + paymentId));
    }

    @Test
    @DisplayName("补账动账本，商户用户 403；未登录 401")
    void onlyPlatformAdmin() {
        String paymentId = insertStalledPayment(19_900);
        Session admin = login("admin", "admin-pass");
        String reviewId = markSettled(PAYMENTS + paymentId + "/manual-review", "线下已打款", admin);

        Session merchant = login(MERCHANT_USER, PASSWORD);
        assertEquals(403, postLedgerEntry(reviewId, merchant).getStatusCode().value());
        assertEquals(0, entryCount("JE-MANUAL-" + paymentId), "被拒的调用不改账本");

        // 未登录用例要先取一次 CSRF，否则会被 CSRF 拦成 403 而不是 401
        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        String token = jsonField(csrf.getBody(), "token");
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        headers.add("X-XSRF-TOKEN", token);
        ResponseEntity<String> anonymous = rest.exchange(
                LOG + "/" + reviewId + "/ledger-entry", HttpMethod.POST, new HttpEntity<>("", headers), String.class);
        assertEquals(401, anonymous.getStatusCode().value());
    }

    private int unbooked(Session session) {
        ResponseEntity<Map> response = get(LOG + "?unbooked=true", session);
        assertEquals(200, response.getStatusCode().value());
        return ((Number) response.getBody().get("total")).intValue();
    }

    private String markSettled(String url, String note, Session session) {
        return mark(url, "MANUAL_SETTLED", note, session);
    }

    @SuppressWarnings("unchecked")
    private String mark(String url, String conclusion, String note, Session session) {
        HttpHeaders headers = headers(session.cookieHeader());
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        String body = "{\"conclusion\":\"" + conclusion + "\",\"note\":\"" + note + "\"}";
        ResponseEntity<Map> response = (ResponseEntity<Map>)
                (ResponseEntity<?>) rest.exchange(url, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
        assertEquals(200, response.getStatusCode().value());
        return (String) response.getBody().get("id");
    }

    @SuppressWarnings("unchecked")
    private ResponseEntity<Map> postLedgerEntry(String reviewId, Session session) {
        HttpHeaders headers = headers(session.cookieHeader());
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        return (ResponseEntity<Map>) (ResponseEntity<?>) rest.exchange(
                LOG + "/" + reviewId + "/ledger-entry", HttpMethod.POST, new HttpEntity<>("", headers), Map.class);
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

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> items(ResponseEntity<Map> response) {
        assertEquals(200, response.getStatusCode().value());
        return (List<Map<String, Object>>) response.getBody().get("items");
    }

    private int entryCount(String entryNo) {
        return jdbc.sql("SELECT COUNT(*) FROM journal_entry WHERE entry_no = :no")
                .param("no", entryNo)
                .query(Long.class)
                .single()
                .intValue();
    }

    private int lineCount(String entryNo) {
        return jdbc.sql("SELECT COUNT(*) FROM journal_line WHERE entry_no = :no")
                .param("no", entryNo)
                .query(Long.class)
                .single()
                .intValue();
    }

    private Long minorOf(String entryNo, String account, String direction) {
        return jdbc.sql("SELECT COALESCE(SUM(amount_minor), 0) FROM journal_line"
                        + " WHERE entry_no = :no AND account_code = :account AND direction = :direction")
                .param("no", entryNo)
                .param("account", account)
                .param("direction", direction)
                .query(Long.class)
                .single();
    }

    private int auditCount(String action, String targetId) {
        return jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = :action AND target_id = :targetId")
                .param("action", action)
                .param("targetId", targetId)
                .query(Long.class)
                .single()
                .intValue();
    }

    private void insertEntry(String entryNo, long amountMinor) {
        jdbc.sql("INSERT INTO journal_entry (entry_no, occurred_at, created_at) VALUES (:no, now(), now())")
                .param("no", entryNo)
                .update();
        jdbc.sql("INSERT INTO journal_line (entry_no, account_code, direction, amount_minor, currency) "
                        + "VALUES (:no, '2201', 'CREDIT', :amount, 'CNY'), (:no, '1101', 'DEBIT', :amount, 'CNY')")
                .param("no", entryNo)
                .param("amount", amountMinor)
                .update();
    }

    private String insertStalledPayment(long amountMinor) {
        String orderNo = "PO-MANUAL-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,"
                        + " amount_minor, currency, status, provider, channel_trade_no,"
                        + " refunded_minor, failure_reason, created_at, updated_at, invoice_id)"
                        + " VALUES (:id, :merchantId, :orderNo, :idem, :amount, 'CNY', 'PAYING', 'fake', NULL,"
                        + " 0, NULL, now(), now() - interval '2 hours', NULL)")
                .param("id", orderNo)
                .param("merchantId", MERCHANT_ID)
                .param("orderNo", orderNo)
                .param("idem", "IDEM-" + UUID.randomUUID())
                .param("amount", amountMinor)
                .update();
        return orderNo;
    }

    private String insertPaidPayment(long amountMinor) {
        String orderNo = "PO-MANUAL-PAID-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,"
                        + " amount_minor, currency, status, provider, channel_trade_no,"
                        + " refunded_minor, failure_reason, created_at, updated_at, invoice_id)"
                        + " VALUES (:id, :merchantId, :orderNo, :idem, :amount, 'CNY', 'SUCCEEDED', 'fake', :tradeNo,"
                        + " 0, NULL, now(), now(), NULL)")
                .param("id", orderNo)
                .param("merchantId", MERCHANT_ID)
                .param("orderNo", orderNo)
                .param("idem", "IDEM-" + UUID.randomUUID())
                .param("amount", amountMinor)
                .param("tradeNo", "CH-" + UUID.randomUUID())
                .update();
        return orderNo;
    }

    private String insertProcessingRefund(String paymentId, long amountMinor) {
        String refundId = "RF-MANUAL-" + UUID.randomUUID();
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
        return new Session(cookieHeader(cookies), cookies.getOrDefault("XSRF-TOKEN", token));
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

    private record Session(String cookieHeader, String csrfToken) {}
}
