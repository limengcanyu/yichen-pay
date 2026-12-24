package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * 账本一致性巡检（ADR 0063）：凭证缺失、借贷不平、金额不符三类差异的判定顺序与租户切片。
 *
 * <p>同类用例共用一个容器，{@link #resetOrders()} 每轮把残留的成功单据置为终态，
 * 避免上一轮的差异混进本轮断言。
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
class LedgerIntegrityIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final String MERCHANT_ID = "MRC-LEDGER";
    private static final String MERCHANT_USER = "ledgerUser";
    private static final String PASSWORD = "pass-123";
    private static final String ENDPOINT = "/api/console/billing/ledger-integrity";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private PaymentApplicationService payments;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void resetOrders() {
        jdbc.sql("UPDATE payment_order SET status = 'CLOSED', updated_at = now() "
                        + "WHERE status IN ('SUCCEEDED', 'PARTIALLY_REFUNDED', 'REFUNDED')")
                .update();
        jdbc.sql("UPDATE refund_order SET status = 'FAILED', updated_at = now() WHERE status = 'SUCCEEDED'")
                .update();
    }

    @Test
    @DisplayName("凭证齐全时没有任何差异，三类分桶全部返回 0")
    @SuppressWarnings("unchecked")
    void reportsNoFindingsWhenLedgerMatches() {
        String paymentId = paidPayment(10_000);
        refund(paymentId, 4_000);
        Session admin = login("admin", "admin-pass");

        Map<String, Object> view = getJson(ENDPOINT + "?limit=50", admin.cookieHeader());

        assertEquals(1, ((Number) view.get("checkedPayments")).intValue());
        assertEquals(1, ((Number) view.get("checkedRefunds")).intValue());
        assertEquals(0, ((Number) view.get("totalFindings")).intValue());
        assertTrue(((List<Object>) view.get("findings")).isEmpty());

        List<Map<String, Object>> buckets = (List<Map<String, Object>>) view.get("byIssue");
        assertEquals(7, buckets.size(), "七类差异固定全量返回，0 也在");
        assertEquals("MISSING_ENTRY", buckets.get(0).get("issue"));
        assertEquals("UNBALANCED_ENTRY", buckets.get(1).get("issue"));
        assertEquals("AMOUNT_MISMATCH", buckets.get(2).get("issue"));
        assertEquals("ORPHAN_ENTRY", buckets.get(3).get("issue"), "孤儿凭证排第四，前三项位置不变");
        assertEquals("SETTLED_WITH_DIFFS", buckets.get(4).get("issue"), "结算差异事后复核排最后，不动前四项位置（ADR 0098）");
        assertEquals("REVERSED_ENTRY", buckets.get(5).get("issue"), "已红冲排第六，不动前五项位置（ADR 0125）");
        buckets.forEach(bucket -> assertEquals(0, ((Number) bucket.get("count")).intValue()));
    }

    @Test
    @DisplayName("支付单被删而凭证还在时报孤儿凭证，方向与凭证缺失相反")
    @SuppressWarnings("unchecked")
    void reportsOrphanEntryWhenPaymentOrderIsGone() {
        String paymentId = paidPayment(10_000);
        jdbc.sql("DELETE FROM payment_order WHERE id = :id")
                .param("id", paymentId)
                .update();
        Session admin = login("admin", "admin-pass");

        Map<String, Object> view = getJson(ENDPOINT + "?limit=50", admin.cookieHeader());

        assertEquals(1, ((Number) view.get("totalFindings")).intValue());
        Map<String, Object> finding = ((List<Map<String, Object>>) view.get("findings")).get(0);
        assertEquals("PAYMENT", finding.get("orderType"), "凭证属于支付链");
        assertEquals(paymentId, finding.get("orderId"), "单号从凭证号剥出来");
        assertEquals("ORPHAN_ENTRY", finding.get("issue"));
        assertEquals(0, ((Number) finding.get("expectedAmountMinor")).longValue(), "单据不存在，应记金额为 0");
        assertEquals(10_000, ((Number) finding.get("actualAmountMinor")).longValue(), "账上还留着这笔钱");
        assertEquals("CNY", finding.get("currency"));
        assertNull(finding.get("merchantId"), "凭证没有商户，孤儿无法归属");
        assertTrue(((Number) view.get("checkedEntries")).intValue() >= 1, "孤儿扫描要报出看了多少条凭证");
        assertEquals(1, bucketCount(view, "ORPHAN_ENTRY"));
    }

    @Test
    @DisplayName("退款单被删而退款凭证还在时报孤儿凭证")
    @SuppressWarnings("unchecked")
    void reportsOrphanEntryWhenRefundOrderIsGone() {
        String paymentId = paidPayment(10_000);
        String refundId = refund(paymentId, 4_000);
        jdbc.sql("DELETE FROM refund_order WHERE id = :id")
                .param("id", refundId)
                .update();
        Session admin = login("admin", "admin-pass");

        Map<String, Object> view = getJson(ENDPOINT + "?limit=50", admin.cookieHeader());

        List<Map<String, Object>> findings = (List<Map<String, Object>>) view.get("findings");
        assertEquals(1, findings.size(), "支付链凭证齐全，只有退款链是孤儿");
        Map<String, Object> finding = findings.get(0);
        assertEquals("REFUND", finding.get("orderType"));
        assertEquals(refundId, finding.get("orderId"));
        assertEquals("ORPHAN_ENTRY", finding.get("issue"));
        assertEquals(4_000, ((Number) finding.get("actualAmountMinor")).longValue());
        assertEquals(0, bucketCount(view, "MISSING_ENTRY"), "孤儿不能被同时算成缺失");
    }

    @Test
    @DisplayName("凭证被删除时报缺失，而不是误判成金额不符")
    @SuppressWarnings("unchecked")
    void reportsMissingEntryBeforeAmountMismatch() {
        String paymentId = paidPayment(10_000);
        deleteEntry("JE-PAY-" + paymentId);
        Session admin = login("admin", "admin-pass");

        Map<String, Object> view = getJson(ENDPOINT + "?limit=50", admin.cookieHeader());

        assertEquals(1, ((Number) view.get("totalFindings")).intValue());
        Map<String, Object> finding = ((List<Map<String, Object>>) view.get("findings")).get(0);
        assertEquals("PAYMENT", finding.get("orderType"));
        assertEquals(paymentId, finding.get("orderId"));
        assertEquals("MISSING_ENTRY", finding.get("issue"));
        assertEquals(10_000, ((Number) finding.get("expectedAmountMinor")).longValue());
        assertEquals(0, ((Number) finding.get("actualAmountMinor")).longValue());
        assertEquals("CNY", finding.get("currency"));
    }

    @Test
    @DisplayName("两条分录同时改额、借贷仍平衡时报金额不符")
    @SuppressWarnings("unchecked")
    void reportsAmountMismatchWhenBothLinesChanged() {
        String paymentId = paidPayment(10_000);
        String entryNo = "JE-PAY-" + paymentId;
        jdbc.sql("UPDATE journal_line SET amount_minor = 9_000 WHERE entry_no = :entryNo")
                .param("entryNo", entryNo)
                .update();
        Session admin = login("admin", "admin-pass");

        Map<String, Object> view = getJson(ENDPOINT + "?limit=50", admin.cookieHeader());

        Map<String, Object> finding = ((List<Map<String, Object>>) view.get("findings")).get(0);
        assertEquals("AMOUNT_MISMATCH", finding.get("issue"));
        assertEquals(10_000, ((Number) finding.get("expectedAmountMinor")).longValue());
        assertEquals(9_000, ((Number) finding.get("actualAmountMinor")).longValue());
        assertEquals(1, bucketCount(view, "AMOUNT_MISMATCH"), "只改两条相同金额，不应落到借贷不平");
    }

    @Test
    @DisplayName("只改一条分录时报借贷不平")
    @SuppressWarnings("unchecked")
    void reportsUnbalancedEntryWhenSingleLineChanged() {
        String paymentId = paidPayment(10_000);
        String entryNo = "JE-PAY-" + paymentId;
        jdbc.sql("UPDATE journal_line SET amount_minor = 9_000 WHERE entry_no = :entryNo AND direction = 'DEBIT'")
                .param("entryNo", entryNo)
                .update();
        Session admin = login("admin", "admin-pass");

        Map<String, Object> view = getJson(ENDPOINT + "?limit=50", admin.cookieHeader());

        Map<String, Object> finding = ((List<Map<String, Object>>) view.get("findings")).get(0);
        assertEquals("UNBALANCED_ENTRY", finding.get("issue"));
        assertEquals(9_000, ((Number) finding.get("actualAmountMinor")).longValue());
        assertEquals(1, bucketCount(view, "UNBALANCED_ENTRY"));
    }

    @Test
    @DisplayName("退款凭证缺失时以退款单身份报出，且支付链不受影响")
    @SuppressWarnings("unchecked")
    void reportsMissingRefundEntry() {
        String paymentId = paidPayment(10_000);
        String refundId = refund(paymentId, 4_000);
        deleteEntry("JE-REFUND-" + refundId);
        Session admin = login("admin", "admin-pass");

        Map<String, Object> view = getJson(ENDPOINT + "?limit=50", admin.cookieHeader());

        assertEquals(1, ((Number) view.get("totalFindings")).intValue());
        Map<String, Object> finding = ((List<Map<String, Object>>) view.get("findings")).get(0);
        assertEquals("REFUND", finding.get("orderType"));
        assertEquals(refundId, finding.get("orderId"));
        assertEquals("MISSING_ENTRY", finding.get("issue"));
        assertEquals(4_000, ((Number) finding.get("expectedAmountMinor")).longValue());
    }

    @Test
    @DisplayName("部分退款与全额退款的支付单都在巡检范围内，凭证缺失都能被发现")
    @SuppressWarnings("unchecked")
    void countsRefundedPayments() {
        String partiallyRefunded = paidPayment(10_000);
        refund(partiallyRefunded, 4_000);
        String fullyRefunded = paidPayment(10_000);
        refund(fullyRefunded, 10_000);
        assertEquals("PARTIALLY_REFUNDED", paymentStatus(partiallyRefunded));
        assertEquals("REFUNDED", paymentStatus(fullyRefunded));
        deleteEntry("JE-PAY-" + partiallyRefunded);
        deleteEntry("JE-PAY-" + fullyRefunded);
        Session admin = login("admin", "admin-pass");

        Map<String, Object> view = getJson(ENDPOINT + "?limit=50", admin.cookieHeader());

        assertEquals(2, ((Number) view.get("checkedPayments")).intValue());
        List<Map<String, Object>> findings = (List<Map<String, Object>>) view.get("findings");
        assertEquals(2, findings.size());
        findings.forEach(finding -> {
            assertEquals("PAYMENT", finding.get("orderType"));
            assertEquals("MISSING_ENTRY", finding.get("issue"));
        });
        List<Object> orderIds =
                findings.stream().map(finding -> finding.get("orderId")).toList();
        assertTrue(orderIds.contains(partiallyRefunded), "部分退款后的支付单不能被漏掉");
        assertTrue(orderIds.contains(fullyRefunded), "全额退款后的支付单不能被漏掉");
    }

    @Test
    @DisplayName("商户用户无权读取全平台账本巡检")
    void rejectsMerchantUser() {
        seedMerchantUser();
        Session merchant = login(MERCHANT_USER, PASSWORD);

        assertEquals(403, get(ENDPOINT, merchant.cookieHeader()).getStatusCode().value());
    }

    @Test
    @DisplayName("未登录读取账本巡检返回 401")
    void rejectsAnonymousRead() {
        assertEquals(401, get(ENDPOINT, null).getStatusCode().value());
    }

    private String paidPayment(long amountMinor) {
        String id = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null, unique("M"), Money.ofMinor(amountMinor, CNY), "账本巡检测试", unique("IDEM")));
        payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        return id;
    }

    private String refund(String paymentId, long amountMinor) {
        return payments.refund(new PaymentApplicationService.RefundCommand(
                null, paymentId, Money.ofMinor(amountMinor, CNY), unique("RIDEM"), "账本巡检退款"));
    }

    private String paymentStatus(String paymentId) {
        return jdbc.sql("SELECT status FROM payment_order WHERE id = :id")
                .param("id", paymentId)
                .query(String.class)
                .single();
    }

    private void deleteEntry(String entryNo) {
        jdbc.sql("DELETE FROM journal_line WHERE entry_no = :entryNo")
                .param("entryNo", entryNo)
                .update();
        assertEquals(
                1,
                jdbc.sql("DELETE FROM journal_entry WHERE entry_no = :entryNo")
                        .param("entryNo", entryNo)
                        .update());
        assertFalse(entryExists(entryNo));
    }

    private boolean entryExists(String entryNo) {
        return jdbc.sql("SELECT COUNT(*) FROM journal_entry WHERE entry_no = :entryNo")
                        .param("entryNo", entryNo)
                        .query(Integer.class)
                        .single()
                > 0;
    }

    @SuppressWarnings("unchecked")
    private static int bucketCount(Map<String, Object> view, String issue) {
        for (Map<String, Object> bucket : (List<Map<String, Object>>) view.get("byIssue")) {
            if (issue.equals(bucket.get("issue"))) {
                return ((Number) bucket.get("count")).intValue();
            }
        }
        return -1;
    }

    private void seedMerchantUser() {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        ON CONFLICT (id) DO UPDATE SET status = 'ACTIVE'
                        """)
                .param("id", MERCHANT_ID)
                .param("code", "ledger")
                .param("name", "账本巡检商户")
                .update();
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        ON CONFLICT (username) DO NOTHING
                        """)
                .param("id", "USR-LEDGER")
                .param("merchantId", MERCHANT_ID)
                .param("username", MERCHANT_USER)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getJson(String path, String cookie) {
        ResponseEntity<Map> response =
                rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value(), "读取巡检结果应成功");
        return response.getBody();
    }

    private ResponseEntity<String> get(String path, String cookie) {
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(cookie)), String.class);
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
