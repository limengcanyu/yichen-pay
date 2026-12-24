package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * 巡检行带出涉及的全部凭证号（ADR 0131）。
 *
 * <p>钉住四件事：各差一条 finding 的 {@code entryNos} 覆盖参与该行的每张凭证且按凭证号升序；
 * 重复入账那行的 {@code redundantEntryNo} 一定在 {@code entryNos} 里；孤儿凭证按 {@code subject_no}
 * 归集后一行能带出多张；缺凭证的行 {@code entryNos} 是空数组而不是 {@code null}（前端直接 map）。
 *
 * <p>这些号随后原样喂给 {@code GET /api/console/ledger/entries} 就能取到分录——下钻路径的闭环用例
 * 在 {@link LedgerEntryLookupIntegrationTest}，这里只管「行上交出的号是对的」。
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
class LedgerIntegrityRowEntriesIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String INTEGRITY = "/api/console/billing/ledger-integrity";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("补了两张的单：金额不符但三张凭证都在行上，按凭证号升序")
    void amountMismatchCarriesEveryEntry() {
        String paymentId = insertSucceededPayment(19_900);
        String auto = "JE-PAY-" + paymentId;
        String first = "JE-MANUAL-" + paymentId;
        String second = "JE-MANUAL-" + paymentId + "#2";
        insertEntry(auto, paymentId, 19_900);
        insertEntry(first, paymentId, 19_900);
        insertEntry(second, paymentId, 19_900);

        Map<String, Object> finding = onlyFinding(getJson(INTEGRITY + "?limit=50"));
        assertEquals("AMOUNT_MISMATCH", finding.get("issue"), "三张不是干净的双记，仍归金额不符");
        assertEquals(List.of(first, second, auto), entryNos(finding), "ADR 0130 限制 1 说的「看不到构成」在这一行被补上：补的两张 + 自动那张全在");
    }

    @Test
    @DisplayName("重复入账那行：多余凭证号一定在 entryNos 里，且只有两张")
    void duplicateCarriesBothEntries() {
        String paymentId = insertSucceededPayment(19_900);
        String auto = "JE-PAY-" + paymentId;
        String manual = "JE-MANUAL-" + paymentId;
        insertEntry(auto, paymentId, 19_900);
        insertEntry(manual, paymentId, 19_900);

        Map<String, Object> finding = onlyFinding(getJson(INTEGRITY + "?limit=50"));
        assertEquals("DUPLICATE_ENTRY", finding.get("issue"));
        assertEquals(List.of(manual, auto), entryNos(finding));
        assertTrue(entryNos(finding).contains((String) finding.get("redundantEntryNo")), "红冲按钮指向的号必须能下钻");
    }

    @Test
    @DisplayName("人工补账孤儿按单归集：一行带出同一单的多张补账凭证")
    void manualOrphanCarriesAllEntriesOfSubject() {
        String ghost = "PO-GHOST-" + UUID.randomUUID();
        String first = "JE-MANUAL-" + ghost;
        String second = "JE-MANUAL-" + ghost + "#2";
        insertEntry(first, ghost, 12_000);
        insertEntry(second, ghost, 12_000);

        Map<String, Object> finding = onlyFinding(getJson(INTEGRITY + "?limit=50"));
        assertEquals("ORPHAN_ENTRY", finding.get("issue"));
        assertEquals("MANUAL", finding.get("orderType"), "补账支按单归集，单据号在 orderId 上");
        assertEquals(ghost, finding.get("orderId"));
        assertEquals(List.of(first, second), entryNos(finding), "同一单补了两次（#2 是一次重补）合成一行，页面上要能展开看是哪两张");
    }

    @Test
    @DisplayName("退款链同样带出凭证号")
    void refundRowCarriesEntries() {
        String paymentId = insertSucceededPayment(19_900);
        String refundId = insertSucceededRefund(paymentId, 5_000);
        insertEntry("JE-PAY-" + paymentId, paymentId, 19_900);
        insertEntry("JE-REFUND-" + refundId, refundId, 5_000);
        String manual = "JE-MANUAL-" + refundId;
        insertEntry(manual, refundId, 5_000);

        Map<String, Object> view = getJson(INTEGRITY + "?limit=50");
        List<Map<String, Object>> findings = findingsOf(view);
        Map<String, Object> refundFinding = findings.stream()
                .filter(row -> "REFUND".equals(row.get("orderType")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("退款链该有一条差异"));
        assertEquals("DUPLICATE_ENTRY", refundFinding.get("issue"));
        assertEquals(List.of(manual, "JE-REFUND-" + refundId), entryNos(refundFinding));
    }

    @Test
    @DisplayName("缺凭证的行：entryNos 是空数组，不是 null")
    void missingEntryCarriesEmptyList() {
        insertSucceededPayment(19_900);

        Map<String, Object> finding = onlyFinding(getJson(INTEGRITY + "?limit=50"));
        assertEquals("MISSING_ENTRY", finding.get("issue"));
        assertNotNull(finding.get("entryNos"), "空数组也要序列化出来，前端不必判 null");
        assertTrue(entryNos(finding).isEmpty());
    }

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
        String orderNo = "PO-M84-2R-" + UUID.randomUUID();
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
        String refundNo = "RD-M84-2R-" + UUID.randomUUID();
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
    private List<String> entryNos(Map<String, Object> finding) {
        return (List<String>) finding.get("entryNos");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> findingsOf(Map<String, Object> view) {
        return (List<Map<String, Object>>) view.get("findings");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> onlyFinding(Map<String, Object> view) {
        List<Map<String, Object>> findings = (List<Map<String, Object>>) view.get("findings");
        assertEquals(1, findings.size(), "本用例只该有一条差异");
        return findings.get(0);
    }

    private ResponseEntity<Map> get(String url, Session session) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        return rest.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), Map.class);
    }

    private Map<String, Object> getJson(String url) {
        ResponseEntity<Map> response = get(url, login());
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
