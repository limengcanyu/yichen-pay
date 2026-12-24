package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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
 * 账本巡检承认人工凭证与红冲（ADR 0125）。
 *
 * <p>M81 的 {@code JE-MANUAL-} 与 M82 的 {@code JE-REVERSAL-} 都不在逐笔链的三个前缀里，于是出现了
 * 「台账说已入账、巡检说凭证缺失」的分裂。这里钉住三件事：补过账的单据不再报缺失、红冲之后单独报
 * {@code REVERSED_ENTRY}（不伪装成从未入账）、人工凭证被改坏时报借贷不平。</p>
 *
 * <p>构造走真实路径：PAYING 单 → 结案 → 补账 → 把状态推进成 SUCCEEDED（模拟渠道后来回调成功，
 * 凭证仍只有人工那张）。只有「改坏分录」那例直接动 SQL，因为它模拟的是有人绕过应用改库。</p>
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
class LedgerIntegrityManualEntryIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String MERCHANT_ID = "MRC-M83";
    private static final String PAYMENTS = "/api/console/payments/";
    private static final String REFUNDS = "/api/console/refunds/";
    private static final String REVIEWS = "/api/console/manual-reviews";
    private static final String ENTRIES = "/api/console/ledger/entries/";
    private static final String INTEGRITY = "/api/console/billing/ledger-integrity";
    private static final String BALANCES = "/api/console/billing/merchant-balances";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void seedMerchant() {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, 'm83', '巡检人工凭证商户', 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", MERCHANT_ID)
                .update();
        // 上一轮的残留会让计数断言飘；与本文件相关的单据在这里一次性推进终态
        jdbc.sql("UPDATE payment_order SET status = 'CLOSED', updated_at = now() "
                        + "WHERE status IN ('SUCCEEDED', 'PARTIALLY_REFUNDED', 'REFUNDED')")
                .update();
        jdbc.sql("UPDATE refund_order SET status = 'FAILED', updated_at = now() WHERE status = 'SUCCEEDED'")
                .update();
    }

    @Test
    @DisplayName("补过账的支付单不再报凭证缺失：账上确实有这笔钱")
    @SuppressWarnings("unchecked")
    void manualEntrySatisfiesPaymentChain() {
        String paymentId = manualSettledPayment(19_900);
        Session admin = login();

        Map<String, Object> view = getJson(INTEGRITY + "?limit=50", admin);
        assertEquals(0, ((Number) view.get("totalFindings")).intValue(), "补账后巡检不该再报这张单");
        assertEquals(1, ((Number) view.get("checkedPayments")).intValue(), "扫到了，只是没差异");
        assertEquals(0, bucketCount(view, "MISSING_ENTRY"));

        // 商户净额也认这笔人工凭证：漏掉它，账本欠商户 199 元而报表说不欠
        assertEquals(19_900L, minor(onlyRow(getJson(BALANCES, admin)), "paidMinor"));
    }

    @Test
    @DisplayName("红冲之后单独报「已红冲」，金额给净额 0 而不是伪装成从未入账")
    @SuppressWarnings("unchecked")
    void reversedManualEntryIsReportedSeparately() {
        String paymentId = manualSettledPayment(19_900);
        Session admin = login();
        assertEquals(
                200,
                postReverse("JE-MANUAL-" + paymentId, "金额记错了单", admin)
                        .getStatusCode()
                        .value());

        Map<String, Object> view = getJson(INTEGRITY + "?limit=50", admin);
        assertEquals(1, ((Number) view.get("totalFindings")).intValue());
        Map<String, Object> finding = onlyFinding(view);
        assertEquals("PAYMENT", finding.get("orderType"));
        assertEquals(paymentId, finding.get("orderId"));
        assertEquals("REVERSED_ENTRY", finding.get("issue"), "红冲单独一类，不能被算成缺失或金额不符");
        assertEquals(19_900, ((Number) finding.get("expectedAmountMinor")).longValue(), "应记金额仍是单据金额");
        assertEquals(0, ((Number) finding.get("actualAmountMinor")).longValue(), "账上净额归零");
        assertEquals(MERCHANT_ID, finding.get("merchantId"));
        assertEquals(0, bucketCount(view, "MISSING_ENTRY"), "补齐过账又冲掉的单不该落进缺失");
        assertEquals(0, bucketCount(view, "AMOUNT_MISMATCH"), "也不该落进金额不符（那是改数的方向）");
        assertEquals(1, bucketCount(view, "REVERSED_ENTRY"));

        assertEquals(0L, minor(onlyRow(getJson(BALANCES, admin)), "paidMinor"), "红冲后商户净额回到 0");
    }

    @Test
    @DisplayName("人工凭证的分录被改坏时报借贷不平，并落到具体单号上")
    @SuppressWarnings("unchecked")
    void tamperedManualEntryIsReportedAsUnbalanced() {
        String paymentId = manualSettledPayment(19_900);
        jdbc.sql("UPDATE journal_line SET amount_minor = 19_000 " + "WHERE entry_no = :entryNo AND direction = 'DEBIT'")
                .param("entryNo", "JE-MANUAL-" + paymentId)
                .update();
        Session admin = login();

        Map<String, Object> finding = onlyFinding(getJson(INTEGRITY + "?limit=50", admin));
        assertEquals("UNBALANCED_ENTRY", finding.get("issue"), "人工凭证也在巡检视野内了");
        assertEquals(paymentId, finding.get("orderId"));
    }

    @Test
    @DisplayName("退款单的补账凭证同样算数，覆盖退款链")
    @SuppressWarnings("unchecked")
    void manualRefundEntrySatisfiesRefundChain() {
        String paymentId = insertStalledPayment(10_000);
        String refundId = insertProcessingRefund(paymentId, 4_500);
        Session admin = login();
        String reviewId = mark(REFUNDS + refundId + "/manual-review", "线下已退", admin);
        assertEquals(200, postLedgerEntry(reviewId, admin).getStatusCode().value());
        succeedRefund(refundId);

        Map<String, Object> view = getJson(INTEGRITY + "?limit=50", admin);
        assertEquals(0, ((Number) view.get("totalFindings")).intValue(), "退款链也要认 JE-MANUAL-");
        assertEquals(1, ((Number) view.get("checkedRefunds")).intValue());
        assertEquals(4_500L, minor(onlyRow(getJson(BALANCES, admin)), "refundedMinor"), "退款补账计入已退");
    }

    @Test
    @DisplayName("七类差异固定全量返回，后两类都追加在末尾")
    @SuppressWarnings("unchecked")
    void bucketsKeepExistingOrder() {
        Session admin = login();
        List<Map<String, Object>> buckets = (List<Map<String, Object>>)
                getJson(INTEGRITY + "?limit=50", admin).get("byIssue");
        assertEquals(7, buckets.size());
        assertEquals("MISSING_ENTRY", buckets.get(0).get("issue"));
        assertEquals("UNBALANCED_ENTRY", buckets.get(1).get("issue"));
        assertEquals("AMOUNT_MISMATCH", buckets.get(2).get("issue"));
        assertEquals("ORPHAN_ENTRY", buckets.get(3).get("issue"));
        assertEquals("SETTLED_WITH_DIFFS", buckets.get(4).get("issue"));
        assertEquals("REVERSED_ENTRY", buckets.get(5).get("issue"), "新增一类追加在末尾，前五项位置不变");
        assertEquals("DUPLICATE_ENTRY", buckets.get(6).get("issue"), "重复入账同样追加在末尾（ADR 0130）");
        buckets.forEach(bucket -> assertEquals(0, ((Number) bucket.get("count")).intValue()));
    }

    // ---- 构造与断言辅助 ----

    /** 真实路径：PAYING 悬置 → 人工结案（线下已结）→ 补账 → 单据推进成成功。 */
    private String manualSettledPayment(long amountMinor) {
        String paymentId = insertStalledPayment(amountMinor);
        Session admin = login();
        String reviewId = mark(PAYMENTS + paymentId + "/manual-review", "线下已打款", admin);
        assertEquals(200, postLedgerEntry(reviewId, admin).getStatusCode().value());
        jdbc.sql("UPDATE payment_order SET status = 'SUCCEEDED', updated_at = now() WHERE id = :id")
                .param("id", paymentId)
                .update();
        return paymentId;
    }

    private void succeedRefund(String refundId) {
        jdbc.sql("UPDATE refund_order SET status = 'SUCCEEDED', updated_at = now() WHERE id = :id")
                .param("id", refundId)
                .update();
    }

    private Map<String, Object> onlyFinding(Map<String, Object> view) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> findings = (List<Map<String, Object>>) view.get("findings");
        assertEquals(1, findings.size(), "本用例只该有一条差异");
        Map<String, Object> finding = findings.get(0);
        assertNull(finding.get("detail"));
        assertTrue(((Number) view.get("checkedEntries")).intValue() >= 0);
        return finding;
    }

    private long bucketCount(Map<String, Object> view, String issue) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> buckets = (List<Map<String, Object>>) view.get("byIssue");
        return buckets.stream()
                .filter(bucket -> issue.equals(bucket.get("issue")))
                .mapToLong(bucket -> ((Number) bucket.get("count")).longValue())
                .findFirst()
                .orElseThrow();
    }

    private long minor(Map<String, Object> row, String field) {
        return ((Number) row.get(field)).longValue();
    }

    private Map<String, Object> onlyRow(Map<String, Object> view) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) view.get("rows");
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    private String mark(String url, String note, Session session) {
        HttpHeaders headers = headers(session.cookieHeader());
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        String body = "{\"conclusion\":\"MANUAL_SETTLED\",\"note\":\"" + note + "\"}";
        ResponseEntity<Map> response = (ResponseEntity<Map>)
                (ResponseEntity<?>) rest.exchange(url, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
        assertEquals(200, response.getStatusCode().value());
        return (String) response.getBody().get("id");
    }

    private ResponseEntity<Map> postLedgerEntry(String reviewId, Session session) {
        HttpHeaders headers = headers(session.cookieHeader());
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", session.csrfToken());
        return (ResponseEntity<Map>) (ResponseEntity<?>) rest.exchange(
                REVIEWS + "/" + reviewId + "/ledger-entry", HttpMethod.POST, new HttpEntity<>("", headers), Map.class);
    }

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
    private Map<String, Object> getJson(String url, Session session) {
        ResponseEntity<Map> response = (ResponseEntity<Map>) (ResponseEntity<?>)
                rest.exchange(url, HttpMethod.GET, new HttpEntity<>(headers(session.cookieHeader())), Map.class);
        assertEquals(200, response.getStatusCode().value());
        return response.getBody();
    }

    private String insertStalledPayment(long amountMinor) {
        String orderNo = "PO-M83-" + UUID.randomUUID();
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

    private String insertProcessingRefund(String paymentId, long amountMinor) {
        String refundId = "RF-M83-" + UUID.randomUUID();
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
