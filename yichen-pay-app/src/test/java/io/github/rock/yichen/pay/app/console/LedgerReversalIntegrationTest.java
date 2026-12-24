package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
 * 补账凭证的红冲（ADR 0124）。
 *
 * <p>红冲是「补错了能改」的唯一正路：不删原凭证、不改原凭证，追加一张方向相反的凭证把净额冲平。
 * 这里钉住三件事：只有人工补账凭证能冲、一张只能冲一次、红冲不改变缺口口径（补账入口继续拒绝）。</p>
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
class LedgerReversalIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String MERCHANT_ID = "MRC-REVERSAL";
    private static final String MERCHANT_USER = "reversalUser";
    private static final String PASSWORD = "pass-123";
    private static final String PAYMENTS = "/api/console/payments/";
    private static final String LOG = "/api/console/manual-reviews";
    private static final String ENTRIES = "/api/console/ledger/entries/";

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
                        VALUES (:id, 'reversal', '红冲商户', 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", MERCHANT_ID)
                .update();
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES ('USR-REVERSAL', :merchantId, :username, :hash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("hash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @Test
    @DisplayName("红冲补账凭证：分录方向反转、原凭证仍在、台账标记已红冲且缺口口径不变")
    void reversesManualEntry() {
        String paymentId = insertStalledPayment(19_900);
        Session admin = login("admin", "admin-pass");
        String reviewId = markSettled(PAYMENTS + paymentId + "/manual-review", "线下已打款", admin);
        assertEquals(200, postLedgerEntry(reviewId, admin).getStatusCode().value());
        assertEquals(0, unbooked(admin), "补账后缺口消失");

        String manualEntryNo = "JE-MANUAL-" + paymentId;
        ResponseEntity<Map> response = postReverse(manualEntryNo, "金额记错了单", admin);
        assertEquals(200, response.getStatusCode().value());
        Map<String, Object> body = response.getBody();
        assertEquals("JE-REVERSAL-" + manualEntryNo, body.get("entryNo"));
        assertEquals(manualEntryNo, body.get("reversedEntryNo"));
        assertEquals(19_900, ((Number) body.get("amountMinor")).intValue(), "冲销总额照抄原凭证");
        assertEquals("CNY", body.get("currency"));
        assertEquals("金额记错了单", body.get("reason"));

        String reversalNo = "JE-REVERSAL-" + manualEntryNo;
        assertEquals(1, entryCount(manualEntryNo), "原凭证不删");
        assertEquals(1, entryCount(reversalNo), "追加一张冲销凭证");
        assertEquals(2, lineCount(reversalNo), "一借一贷照抄条数");
        assertEquals(
                minorOf(reversalNo, "2201", "DEBIT"),
                minorOf(reversalNo, "1101", "CREDIT"),
                "补账是借 1101 / 贷 2201，红冲反过来：借 2201 / 贷 1101");
        assertEquals(19_900, minorOf(reversalNo, "2201", "DEBIT").intValue(), "金额不因红冲而变");

        Map<String, Object> listed = items(get(LOG, admin)).get(0);
        assertEquals(Boolean.TRUE, listed.get("hasLedgerEntry"), "红冲不抹掉「有人处理过」这个事实");
        assertEquals(Boolean.TRUE, listed.get("entryReversed"), "界面要能看出已红冲");
        assertEquals(manualEntryNo, listed.get("ledgerEntryNo"), "凭证号仍指向原凭证");
        assertEquals(
                0,
                ((Number) get(LOG + "/summary", admin).getBody().get("settledUnbooked")).intValue(),
                "红冲不把缺口算回来（ADR 0124 第 3 条）");
        assertEquals(409, postLedgerEntry(reviewId, admin).getStatusCode().value(), "红冲后也不能重补：凭证号幂等，重补会被静默吞掉");
        assertEquals(1, auditCount("MANUAL_ENTRY_REVERSE", reversalNo), "红冲要留痕");
    }

    @Test
    @DisplayName("同一凭证重复红冲 409，账上仍只有一张冲销凭证")
    void rejectsSecondReversal() {
        String paymentId = insertStalledPayment(8_800);
        Session admin = login("admin", "admin-pass");
        String reviewId = markSettled(PAYMENTS + paymentId + "/manual-review", "线下已打款", admin);
        String manualEntryNo = "JE-MANUAL-" + paymentId;
        assertEquals(200, postLedgerEntry(reviewId, admin).getStatusCode().value(), "先有一张补账凭证才谈得上红冲");
        assertEquals(
                200, postReverse(manualEntryNo, "记错", admin).getStatusCode().value());

        assertEquals(
                409, postReverse(manualEntryNo, "再冲一次", admin).getStatusCode().value());
        assertEquals(1, entryCount("JE-REVERSAL-" + manualEntryNo), "重复提交不会写出第二张");
        assertEquals(2, lineCount("JE-REVERSAL-" + manualEntryNo), "也不会重复追加分录");
    }

    @Test
    @DisplayName("自动记账凭证不能红冲：渠道事实不归人改")
    void rejectsAutomaticEntry() {
        String paymentId = insertStalledPayment(19_900);
        insertEntry("JE-PAY-" + paymentId, 19_900);
        Session admin = login("admin", "admin-pass");

        assertEquals(
                409,
                postReverse("JE-PAY-" + paymentId, "想改渠道账", admin)
                        .getStatusCode()
                        .value());
        assertEquals(0, entryCount("JE-REVERSAL-JE-PAY-" + paymentId));
    }

    @Test
    @DisplayName("凭证不存在 404；原因必填且不超 200 字")
    void validatesReasonAndExistence() {
        Session admin = login("admin", "admin-pass");

        assertEquals(
                404,
                postReverse("JE-MANUAL-PO-NOT-EXIST", "随便", admin)
                        .getStatusCode()
                        .value());
        assertEquals(
                400, postReverse("JE-MANUAL-PO-ANY", "", admin).getStatusCode().value(), "原因不能为空");
        assertEquals(
                400,
                postReverse("JE-MANUAL-PO-ANY", "原".repeat(201), admin)
                        .getStatusCode()
                        .value(),
                "超长直接拒，不截断");
    }

    @Test
    @DisplayName("红冲动账本，商户用户 403；未登录 401")
    void onlyPlatformAdmin() {
        String paymentId = insertStalledPayment(19_900);
        Session admin = login("admin", "admin-pass");
        markSettled(PAYMENTS + paymentId + "/manual-review", "线下已打款", admin);
        String manualEntryNo = "JE-MANUAL-" + paymentId;

        Session merchant = login(MERCHANT_USER, PASSWORD);
        assertEquals(
                403,
                postReverse(manualEntryNo, "商户也想冲", merchant).getStatusCode().value());
        assertEquals(0, entryCount("JE-REVERSAL-" + manualEntryNo), "被拒的调用不改账本");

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
                ENTRIES + manualEntryNo + "/reverse",
                HttpMethod.POST,
                new HttpEntity<>("{\"reason\":\"未登录\"}", headers),
                String.class);
        assertEquals(401, anonymous.getStatusCode().value());
    }

    private int unbooked(Session session) {
        ResponseEntity<Map> response = get(LOG + "?unbooked=true", session);
        assertEquals(200, response.getStatusCode().value());
        return ((Number) response.getBody().get("total")).intValue();
    }

    private String markSettled(String url, String note, Session session) {
        HttpHeaders headers = headers(session.cookieHeader());
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        String body = "{\"conclusion\":\"MANUAL_SETTLED\",\"note\":\"" + note + "\"}";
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
    private ResponseEntity<Map> postReverse(String entryNo, String reason, Session session) {
        HttpHeaders headers = headers(session.cookieHeader());
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        return (ResponseEntity<Map>) (ResponseEntity<?>) rest.exchange(
                ENTRIES + entryNo + "/reverse",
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
        String orderNo = "PO-REVERSAL-" + UUID.randomUUID();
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
