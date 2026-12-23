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

/**
 * 线下已了结的账本留痕核对（ADR 0122）。
 *
 * <p>缺口只在 {@code MANUAL_SETTLED} 上成立：它是唯一声称资金已在系统外动过的结论，也只有它对
 * 「账上有没有 {@code JE-PAY-<单号>} / {@code JE-REFUND-<单号>}」敏感。{@code CHANNEL_ABSENT} 天然
 * 无凭证（渠道确认没这笔），做成缺口就是天天误报。</p>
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
class ConsoleManualReviewUnbookedIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String MERCHANT_ID = "MRC-UNBOOKED";
    private static final String PAYMENTS = "/api/console/payments/";
    private static final String REFUNDS = "/api/console/refunds/";
    private static final String LOG = "/api/console/manual-reviews";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void seed() {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, 'unbooked', '账本留痕商户', 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", MERCHANT_ID)
                .update();
        jdbc.sql(
                        """
                        DELETE FROM manual_review mr
                        WHERE mr.target_id IN (SELECT po.id FROM payment_order po WHERE po.merchant_id = :m)
                           OR mr.target_id IN (SELECT ro.id FROM refund_order ro
                                               JOIN payment_order po ON po.id = ro.payment_order_id
                                               WHERE po.merchant_id = :m)
                        """)
                .param("m", MERCHANT_ID)
                .update();
    }

    @Test
    @DisplayName("线下已了结但没有凭证：行上标未入账，unbooked 过滤命中，汇总计数为一")
    void settledWithoutEntryIsUnbooked() {
        String paymentId = insertStalledPayment();
        Session admin = login("admin", "admin-pass");
        postMark(PAYMENTS + paymentId + "/manual-review", "MANUAL_SETTLED", "线下已打款", admin);

        Map<String, Object> row = items(get(LOG, admin)).get(0);
        assertEquals("MANUAL_SETTLED", row.get("conclusion"));
        assertEquals(Boolean.FALSE, row.get("hasLedgerEntry"), "账上还没有 JE-PAY-<单号>");

        ResponseEntity<Map> filtered = get(LOG + "?unbooked=true", admin);
        assertEquals(1, ((Number) filtered.getBody().get("total")).intValue());
        assertEquals(paymentId, items(filtered).get(0).get("targetId"));

        Map<String, Object> summary = get(LOG + "/summary", admin).getBody();
        assertEquals(1, ((Number) summary.get("settledUnbooked")).intValue());
    }

    @Test
    @DisplayName("补上凭证后缺口闭合，行与本人都还显示已了结")
    void entryClosesTheGap() {
        String paymentId = insertStalledPayment();
        Session admin = login("admin", "admin-pass");
        postMark(PAYMENTS + paymentId + "/manual-review", "MANUAL_SETTLED", "线下已打款", admin);
        insertEntry("JE-PAY-" + paymentId, 19_900);

        assertEquals(0, total(LOG + "?unbooked=true", admin), "账上有了就不再是缺口");
        Map<String, Object> row = items(get(LOG, admin)).get(0);
        assertEquals("MANUAL_SETTLED", row.get("conclusion"), "凭证出现不改人的判断");
        assertEquals(Boolean.TRUE, row.get("hasLedgerEntry"));
        assertEquals(0, ((Number) get(LOG + "/summary", admin).getBody().get("settledUnbooked")).intValue());
    }

    @Test
    @DisplayName("渠道查无此笔的结案天然无凭证，不算缺口")
    void channelAbsentIsNeverAGap() {
        String paymentId = insertStalledPayment();
        Session admin = login("admin", "admin-pass");
        postMark(PAYMENTS + paymentId + "/manual-review", "CHANNEL_ABSENT", "渠道查无此笔", admin);

        assertEquals(0, total(LOG + "?unbooked=true", admin));
        Map<String, Object> row = items(get(LOG, admin)).get(0);
        assertEquals(Boolean.FALSE, row.get("hasLedgerEntry"), "确实没有凭证，但这不是缺口");
        assertEquals(0, ((Number) get(LOG + "/summary", admin).getBody().get("settledUnbooked")).intValue());
    }

    @Test
    @DisplayName("撤销结案后缺口消失；退款链凭证号走 JE-REFUND-")
    void revokeClearsAndRefundUsesOwnPrefix() {
        String paymentId = insertStalledPayment();
        String refundId = insertProcessingRefund(insertPaidPayment(300));
        Session admin = login("admin", "admin-pass");
        Map<String, Object> mark = postMark(PAYMENTS + paymentId + "/manual-review", "MANUAL_SETTLED", "", admin)
                .getBody();
        postMark(REFUNDS + refundId + "/manual-review", "MANUAL_SETTLED", "线下已退", admin);

        assertEquals(2, total(LOG + "?unbooked=true", admin), "两条都已了结、都还没凭证");

        // 只给退款补凭证：支付那张仍是缺口
        insertEntry("JE-REFUND-" + refundId, 300);
        ResponseEntity<Map> afterRefund = get(LOG + "?unbooked=true", admin);
        assertEquals(1, ((Number) afterRefund.getBody().get("total")).intValue());
        assertEquals(paymentId, items(afterRefund).get(0).get("targetId"));

        postRevoke((String) mark.get("id"), "结案错了", admin);
        assertEquals(0, total(LOG + "?unbooked=true", admin), "撤销结案后这条不再是承诺，缺口随之消失");
        assertEquals(0, ((Number) get(LOG + "/summary", admin).getBody().get("settledUnbooked")).intValue());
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

    private String insertStalledPayment() {
        String orderNo = "PO-UNBOOKED-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,"
                        + " amount_minor, currency, status, provider, channel_trade_no,"
                        + " refunded_minor, failure_reason, created_at, updated_at, invoice_id)"
                        + " VALUES (:id, :merchantId, :orderNo, :idem, 19900, 'CNY', 'PAYING', 'fake', NULL,"
                        + " 0, NULL, now(), now() - interval '2 hours', NULL)")
                .param("id", orderNo)
                .param("merchantId", MERCHANT_ID)
                .param("orderNo", orderNo)
                .param("idem", "IDEM-" + UUID.randomUUID())
                .update();
        return orderNo;
    }

    private String insertPaidPayment(long amountMinor) {
        String orderNo = "PO-UNBOOKED-PAID-" + UUID.randomUUID();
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

    private String insertProcessingRefund(String paymentId) {
        String refundId = "RF-UNBOOKED-" + UUID.randomUUID();
        jdbc.sql("UPDATE payment_order SET status = 'REFUNDING', updated_at = now() WHERE id = :id")
                .param("id", paymentId)
                .update();
        jdbc.sql("INSERT INTO refund_order (id, payment_order_id, idempotency_key, amount_minor, currency,"
                        + " status, channel_refund_no, failure_reason, created_at, updated_at)"
                        + " VALUES (:id, :paymentId, :idem, 300, 'CNY', 'PROCESSING', NULL, NULL, now(), now())")
                .param("id", refundId)
                .param("paymentId", paymentId)
                .param("idem", "RIDEM-" + UUID.randomUUID())
                .update();
        return refundId;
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
