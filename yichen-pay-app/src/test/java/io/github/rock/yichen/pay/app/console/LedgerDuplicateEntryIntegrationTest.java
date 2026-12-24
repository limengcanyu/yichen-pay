package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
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
 * 账本巡检识别重复入账（ADR 0130）。
 *
 * <p>钉住五件事：自动凭证与等额人工补账并存要报 {@code DUPLICATE_ENTRY} 并交出多余那张的凭证号；
 * 人工那张已红冲就不再是重复；金额不等（补多/补少）仍归 {@code AMOUNT_MISMATCH}；两张人工凭证
 * 也不是「干净的双记」，仍归金额不符；退款链同样识别，且只补过账的单不误报（M83-2 避让路径）。
 *
 * <p>凭证一律直接写库：这批双记是 ADR 0126 之前「先查再写」留下的存量，走应用路径造不出来
 * （M83-2/M83-3 之后自动记账会避让、并发也被行锁串行化）。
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
class LedgerDuplicateEntryIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String INTEGRITY = "/api/console/billing/ledger-integrity";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("自动凭证与等额补账凭证并存：报重复入账，多余的是人工那张")
    void autoAndManualBothFullAmountIsDuplicate() {
        String paymentId = insertSucceededPayment(19_900);
        insertEntry("JE-PAY-" + paymentId, paymentId, 19_900);
        insertEntry("JE-MANUAL-" + paymentId, paymentId, 19_900);

        Map<String, Object> finding = onlyFinding(getJson(INTEGRITY + "?limit=50"));
        assertEquals("DUPLICATE_ENTRY", finding.get("issue"), "两条链各记一次全额，是重复而不是金额不符");
        assertEquals("PAYMENT", finding.get("orderType"));
        assertEquals(paymentId, finding.get("orderId"));
        assertEquals(19_900L, minor(finding, "expectedAmountMinor"));
        assertEquals(39_800L, minor(finding, "actualAmountMinor"), "净借方是应记金额的两倍");
        assertEquals(
                "JE-MANUAL-" + paymentId, finding.get("redundantEntryNo"), "多余的是人工那张：自动凭证是回调的真相，补账是在「没有自动记账」的错误前提下补的");
    }

    @Test
    @DisplayName("人工那张已红冲：净额归位，不是重复")
    void reversedManualEntryIsNotDuplicate() {
        String paymentId = insertSucceededPayment(19_900);
        insertEntry("JE-PAY-" + paymentId, paymentId, 19_900);
        insertEntry("JE-MANUAL-" + paymentId, paymentId, 19_900);
        insertEntry("JE-REVERSAL-JE-MANUAL-" + paymentId, paymentId, 19_900);

        Map<String, Object> view = getJson(INTEGRITY + "?limit=50");
        assertEquals(0, ((Number) view.get("totalFindings")).intValue(), "红冲把补账抵掉，账上只剩自动那一次");
        assertEquals(1, ((Number) view.get("checkedPayments")).intValue(), "单据确实进了扫描");
    }

    @Test
    @DisplayName("补账金额与自动凭证不等：仍是金额不符，不是重复")
    void partialManualEntryIsAmountMismatch() {
        String paymentId = insertSucceededPayment(19_900);
        insertEntry("JE-PAY-" + paymentId, paymentId, 19_900);
        insertEntry("JE-MANUAL-" + paymentId, paymentId, 10_000);

        Map<String, Object> finding = onlyFinding(getJson(INTEGRITY + "?limit=50"));
        assertEquals("AMOUNT_MISMATCH", finding.get("issue"), "人工链不是全额，说明补的是别的事（补少了），处置动作与「红冲多余的」不同");
        assertNull(finding.get("redundantEntryNo"), "只有重复入账才交出多余凭证号");
    }

    @Test
    @DisplayName("同一单两张补账凭证：仍归金额不符，重复入账只管「各记一次」")
    void twoManualEntriesIsAmountMismatch() {
        String paymentId = insertSucceededPayment(19_900);
        insertEntry("JE-PAY-" + paymentId, paymentId, 19_900);
        insertEntry("JE-MANUAL-" + paymentId, paymentId, 19_900);
        insertEntry("JE-MANUAL-" + paymentId + "#2", paymentId, 19_900);

        Map<String, Object> finding = onlyFinding(getJson(INTEGRITY + "?limit=50"));
        assertEquals("AMOUNT_MISMATCH", finding.get("issue"), "补了两张不是干净的双记，要先看具体是哪几张（ADR 0130 限制 1）");
        assertNull(finding.get("redundantEntryNo"));
    }

    @Test
    @DisplayName("只有补账凭证、没有自动凭证：不是重复（M83-2 避让路径）")
    void manualOnlyIsNotDuplicate() {
        String paymentId = insertSucceededPayment(19_900);
        insertEntry("JE-MANUAL-" + paymentId, paymentId, 19_900);

        Map<String, Object> view = getJson(INTEGRITY + "?limit=50");
        assertEquals(0, ((Number) view.get("totalFindings")).intValue(), "补过账的单不该既不是缺失也不是重复");
    }

    @Test
    @DisplayName("退款链同样识别重复入账")
    void refundChainDetectsDuplicate() {
        String paymentId = insertSucceededPayment(30_000);
        // 支付链先记对，否则它会先报「凭证缺失」，把本用例要看的退款行挤掉
        insertEntry("JE-PAY-" + paymentId, paymentId, 30_000);
        String refundId = insertSucceededRefund(paymentId, 12_000);
        insertEntry("JE-REFUND-" + refundId, refundId, 12_000);
        insertEntry("JE-MANUAL-" + refundId, refundId, 12_000);

        Map<String, Object> refund = onlyFinding(getJson(INTEGRITY + "?limit=50"));
        assertEquals("REFUND", refund.get("orderType"));
        assertEquals("DUPLICATE_ENTRY", refund.get("issue"));
        assertEquals(refundId, refund.get("orderId"));
        assertEquals(12_000L, minor(refund, "expectedAmountMinor"));
        assertEquals(24_000L, minor(refund, "actualAmountMinor"));
        assertEquals("JE-MANUAL-" + refundId, refund.get("redundantEntryNo"));
    }

    // ---- 构造与断言辅助 ----

    /** 直接写一张平衡的凭证：借方 1101、贷方 2201。 */
    private void insertEntry(String entryNo, String subjectNo, long amountMinor) {
        jdbc.sql(
                        """
                        INSERT INTO journal_entry (entry_no, subject_no, occurred_at, created_at)
                        VALUES (:entryNo, :subjectNo, now(), now())
                        """)
                .param("entryNo", entryNo)
                .param("subjectNo", subjectNo)
                .update();
        jdbc.sql(
                        """
                        INSERT INTO journal_line (entry_no, account_code, direction, amount_minor, currency)
                        VALUES (:entryNo, '1101', 'DEBIT', :amount, 'CNY'),
                               (:entryNo, '2201', 'CREDIT', :amount, 'CNY')
                        """)
                .param("entryNo", entryNo)
                .param("amount", amountMinor)
                .update();
    }

    private String insertSucceededPayment(long amountMinor) {
        String orderNo = "PO-M84-1-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,"
                        + " amount_minor, currency, status, provider, channel_trade_no,"
                        + " refunded_minor, failure_reason, created_at, updated_at, invoice_id)"
                        + " VALUES (:id, 'MRC-DEFAULT', :orderNo, :idem, :amount, 'CNY', 'SUCCEEDED', 'fake', :tradeNo,"
                        + " 0, NULL, now(), now(), NULL)")
                .param("id", orderNo)
                .param("orderNo", orderNo)
                .param("idem", "IDEM-" + UUID.randomUUID())
                .param("amount", amountMinor)
                .param("tradeNo", "CH-" + UUID.randomUUID())
                .update();
        return orderNo;
    }

    private String insertSucceededRefund(String paymentId, long amountMinor) {
        String refundNo = "RD-M84-1-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO refund_order (id, payment_order_id, idempotency_key, amount_minor, currency,"
                        + " status, channel_refund_no, failure_reason, created_at, updated_at)"
                        + " VALUES (:id, :paymentId, :idem, :amount, 'CNY', 'SUCCEEDED', :channelRefundNo, NULL,"
                        + " now(), now())")
                .param("id", refundNo)
                .param("paymentId", paymentId)
                .param("idem", "IDEM-" + UUID.randomUUID())
                .param("amount", amountMinor)
                .param("channelRefundNo", "CR-" + UUID.randomUUID())
                .update();
        return refundNo;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> onlyFinding(Map<String, Object> view) {
        List<Map<String, Object>> findings = (List<Map<String, Object>>) view.get("findings");
        assertEquals(1, findings.size(), "本用例只该有一条差异");
        return findings.get(0);
    }

    private long minor(Map<String, Object> row, String field) {
        return ((Number) row.get(field)).longValue();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getJson(String url) {
        Session session = login();
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        ResponseEntity<Map> response = (ResponseEntity<Map>)
                (ResponseEntity<?>) rest.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), Map.class);
        assertEquals(200, response.getStatusCode().value());
        return response.getBody();
    }

    private record Session(String cookieHeader) {}

    private Session login() {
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
        return new Session(cookieHeader(cookies));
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
        String needle = "\"" + field + "\"";
        int key = body.indexOf(needle);
        if (key < 0) {
            return null;
        }
        int colon = body.indexOf(':', key + needle.length());
        int start = body.indexOf('"', colon + 1);
        int end = body.indexOf('"', start + 1);
        return body.substring(start + 1, end);
    }
}
