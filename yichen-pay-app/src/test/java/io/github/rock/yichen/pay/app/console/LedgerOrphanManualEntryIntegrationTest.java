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
 * 孤儿扫描覆盖人工补账与红冲（ADR 0129）。
 *
 * <p>钉住四件事：补账凭证指向不存在的单要报；同一单多张补账凭证只报一行（借方合计求和，
 * 不能按凭证号分组把同一笔钱刷成三行）；补账指向真实支付单不报；无源红冲要报且单号给原凭证号。
 *
 * <p>构造全部直接写 {@code journal_entry} / {@code journal_line}：这几支扫的是「有人绕过应用写库」
 * 留下的账，走应用路径反而造不出孤儿。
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
class LedgerOrphanManualEntryIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String INTEGRITY = "/api/console/billing/ledger-integrity";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("补账凭证指向不存在的单：报孤儿，类型是补账而不是支付")
    void manualEntryToMissingOrderIsOrphan() {
        insertEntry("JE-MANUAL-PO-GHOST-1", "PO-GHOST-1", 12_000);

        Map<String, Object> view = getJson(INTEGRITY + "?limit=50");
        assertEquals(1, ((Number) view.get("totalFindings")).intValue());

        Map<String, Object> finding = onlyFinding(view);
        assertEquals("ORPHAN_ENTRY", finding.get("issue"));
        assertEquals("MANUAL", finding.get("orderType"), "单号格式不是类型来源，类型由扫描分支决定");
        assertEquals("PO-GHOST-1", finding.get("orderId"), "单号取 subject_no，不能是带前缀或 #n 的凭证号");
        assertEquals(0L, minor(finding, "expectedAmountMinor"), "单据不存在，应记金额为 0（ADR 0089 决策 6）");
        assertEquals(12_000L, minor(finding, "actualAmountMinor"), "账上多出的借方合计");
        assertNull(finding.get("merchantId"), "凭证没有商户，孤儿无法归属");
    }

    @Test
    @DisplayName("同一单两张补账凭证只报一行：按单归集，金额求和")
    void multipleManualEntriesForSameOrderCollapseToOne() {
        insertEntry("JE-MANUAL-PO-GHOST-2", "PO-GHOST-2", 10_000);
        insertEntry("JE-MANUAL-PO-GHOST-2#2", "PO-GHOST-2", 20_000);

        Map<String, Object> view = getJson(INTEGRITY + "?limit=50");
        assertEquals(1, ((Number) view.get("totalFindings")).intValue(), "#2 不该再刷一行");
        assertEquals(30_000L, minor(onlyFinding(view), "actualAmountMinor"), "分组用 subject_no 而不是凭证号，同一笔钱的两张凭证要合并");
    }

    @Test
    @DisplayName("补账指向真实支付单：不是孤儿")
    void manualEntryPointingToExistingPaymentIsNotOrphan() {
        String paymentId = insertStalledPayment(15_000);
        insertEntry("JE-MANUAL-" + paymentId, paymentId, 15_000);

        Map<String, Object> view = getJson(INTEGRITY + "?limit=50");
        assertEquals(0, ((Number) view.get("totalFindings")).intValue(), "单还在，这笔钱有主");
        assertEquals(1, ((Number) view.get("checkedEntries")).intValue(), "凭证确实进了扫描");
    }

    @Test
    @DisplayName("无源红冲：原凭证不存在就报，单号给被冲的凭证号")
    void reversalOfMissingEntryIsOrphan() {
        insertEntry("JE-REVERSAL-JE-MANUAL-PO-GHOST-3", "PO-GHOST-3", 8_000);

        Map<String, Object> finding = onlyFinding(getJson(INTEGRITY + "?limit=50"));
        assertEquals("ORPHAN_ENTRY", finding.get("issue"));
        assertEquals("REVERSAL", finding.get("orderType"));
        assertEquals("JE-MANUAL-PO-GHOST-3", finding.get("orderId"), "红冲行要指向被冲的原凭证号，运营才知道该去找哪张凭证");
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

    private String insertStalledPayment(long amountMinor) {
        String orderNo = "PO-M83-5-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO payment_order (id, merchant_id, merchant_order_no, idempotency_key,"
                        + " amount_minor, currency, status, provider, channel_trade_no,"
                        + " refunded_minor, failure_reason, created_at, updated_at, invoice_id)"
                        + " VALUES (:id, 'MRC-DEFAULT', :orderNo, :idem, :amount, 'CNY', 'PAYING', 'fake', NULL,"
                        + " 0, NULL, now(), now() - interval '2 hours', NULL)")
                .param("id", orderNo)
                .param("orderNo", orderNo)
                .param("idem", "IDEM-" + UUID.randomUUID())
                .param("amount", amountMinor)
                .update();
        return orderNo;
    }

    private Map<String, Object> onlyFinding(Map<String, Object> view) {
        @SuppressWarnings("unchecked")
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
