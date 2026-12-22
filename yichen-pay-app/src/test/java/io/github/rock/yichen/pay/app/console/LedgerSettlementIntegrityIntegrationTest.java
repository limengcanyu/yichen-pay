package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.core.money.Money;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Currency;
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
 * 账本巡检的结算链（ADR 0094）：已出账批次与 {@code JE-SETTLE-<批次号>} 凭证逐笔比对。
 *
 * <p>断言不去数全局差异，只在自己造的批次上找结论——同类用例共用容器，别处的差异不该让本类变红。
 * 三类差异的判定顺序与支付/退款链同一套实现（缺失 → 借贷不平 → 金额不符），这里只验证结算链真的接进了那套判定。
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
class LedgerSettlementIntegrityIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final String ENDPOINT = "/api/console/billing/ledger-integrity";
    private static final String SETTLEMENTS = "/api/console/settlements";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final LocalDate FROM = LocalDate.now(ZONE).minusDays(1);
    private static final LocalDate TO = LocalDate.now(ZONE).plusDays(1);

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private PaymentApplicationService payments;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("正常出账后结算凭证与批次净额一致，差异里没有结算行")
    void consistentPayoutHasNoFinding() {
        String batchId = settledBatch(10_000, 4_000);
        String cookie = loginAdmin();

        Map<String, Object> view = integrity(cookie);

        assertTrue(((Number) view.get("checkedSettlements")).intValue() >= 1, "结算批次要进巡检覆盖面");
        assertTrue(findings(view).stream().noneMatch(row -> batchId.equals(row.get("orderId"))));
    }

    @Test
    @DisplayName("结算凭证金额被改动时报金额不符，应记金额取批次净额")
    void reportsAmountMismatch() {
        String batchId = settledBatch(10_000, 4_000);
        // 两条分录一起减 100：借贷仍然相等，只有金额与净额对不上，才会落到 AMOUNT_MISMATCH
        jdbc.sql("UPDATE journal_line SET amount_minor = amount_minor - 100 WHERE entry_no = :entryNo")
                .param("entryNo", "JE-SETTLE-" + batchId)
                .update();

        Map<String, Object> finding = findingOf(integrity(loginAdmin()), batchId);
        assertEquals("SETTLEMENT", finding.get("orderType"));
        assertEquals("AMOUNT_MISMATCH", finding.get("issue"));
        assertEquals(6_000, ((Number) finding.get("expectedAmountMinor")).longValue(), "应记金额是批次净额");
        assertEquals(5_900, ((Number) finding.get("actualAmountMinor")).longValue());
        assertEquals("CNY", finding.get("currency"));
    }

    @Test
    @DisplayName("结算凭证被删时报凭证缺失：钱已经付出去，账上却没有这笔")
    void reportsMissingEntry() {
        String batchId = settledBatch(10_000, 4_000);
        jdbc.sql("DELETE FROM journal_line WHERE entry_no = :entryNo")
                .param("entryNo", "JE-SETTLE-" + batchId)
                .update();
        jdbc.sql("DELETE FROM journal_entry WHERE entry_no = :entryNo")
                .param("entryNo", "JE-SETTLE-" + batchId)
                .update();

        Map<String, Object> finding = findingOf(integrity(loginAdmin()), batchId);
        assertEquals("SETTLEMENT", finding.get("orderType"));
        assertEquals("MISSING_ENTRY", finding.get("issue"));
        assertEquals(6_000, ((Number) finding.get("expectedAmountMinor")).longValue());
        assertEquals(0, ((Number) finding.get("actualAmountMinor")).longValue(), "凭证不在，借方合计为 0");
    }

    @Test
    @DisplayName("批次存在但凭证号对不上时也报缺失，不会静默当成一致")
    void reportsMissingEntryWhenEntryNoIsBlank() {
        String batchId = settledBatch(10_000, 0);
        jdbc.sql("UPDATE settlement_batch SET journal_entry_no = NULL WHERE id = :id")
                .param("id", batchId)
                .update();

        Map<String, Object> finding = findingOf(integrity(loginAdmin()), batchId);
        assertEquals("MISSING_ENTRY", finding.get("issue"));
        assertEquals(10_000, ((Number) finding.get("expectedAmountMinor")).longValue());
    }

    @Test
    @DisplayName("结算凭证找不到批次时报孤儿凭证，单号从凭证号剥出")
    void reportsOrphanSettlementEntry() {
        String ghost = "STL-GHOST" + UUID.randomUUID().toString().substring(0, 6);
        insertEntry("JE-SETTLE-" + ghost, 7_000);

        Map<String, Object> finding = findingOf(integrity(loginAdmin()), ghost);
        assertEquals("SETTLEMENT", finding.get("orderType"));
        assertEquals("ORPHAN_ENTRY", finding.get("issue"));
        assertEquals(0, ((Number) finding.get("expectedAmountMinor")).longValue(), "批次不存在，应记金额为 0");
        assertEquals(7_000, ((Number) finding.get("actualAmountMinor")).longValue());
        assertEquals(null, finding.get("merchantId"), "凭证没有商户，孤儿无法归属");
    }

    @Test
    @DisplayName("冲红后原结算凭证仍要逐笔对得上：只改反向凭证时报金额不符（ADR 0095）")
    void reportsReversalAmountMismatch() {
        String batchId = reversedBatch(10_000, 4_000);
        // 两条分录一起减 100：借贷仍相等，只有金额与净额对不上
        jdbc.sql("UPDATE journal_line SET amount_minor = amount_minor - 100 WHERE entry_no = :entryNo")
                .param("entryNo", "JE-UNSETTLE-" + batchId)
                .update();

        Map<String, Object> finding = findingOf(integrity(loginAdmin()), batchId);
        assertEquals("SETTLEMENT", finding.get("orderType"));
        assertEquals("AMOUNT_MISMATCH", finding.get("issue"));
        assertEquals(6_000, ((Number) finding.get("expectedAmountMinor")).longValue(), "反向凭证也要冲净额那么多");
        assertEquals(5_900, ((Number) finding.get("actualAmountMinor")).longValue(), "凭证侧按借方合计");
    }

    @Test
    @DisplayName("冲红凭证被删时报凭证缺失：批次说钱退回去了，账上却没有这张")
    void reportsMissingReversalEntry() {
        String batchId = reversedBatch(10_000, 4_000);
        jdbc.sql("DELETE FROM journal_line WHERE entry_no = :entryNo")
                .param("entryNo", "JE-UNSETTLE-" + batchId)
                .update();
        jdbc.sql("DELETE FROM journal_entry WHERE entry_no = :entryNo")
                .param("entryNo", "JE-UNSETTLE-" + batchId)
                .update();

        Map<String, Object> finding = findingOf(integrity(loginAdmin()), batchId);
        assertEquals("SETTLEMENT", finding.get("orderType"));
        assertEquals("MISSING_ENTRY", finding.get("issue"));
        assertEquals(6_000, ((Number) finding.get("expectedAmountMinor")).longValue());
        assertEquals(0, ((Number) finding.get("actualAmountMinor")).longValue());
    }

    @Test
    @DisplayName("冲红凭证找不到批次时报孤儿：JE-UNSETTLE- 前缀剥出批次号后必须匹配到 reversal_entry_no")
    void reportsOrphanReversalEntry() {
        String ghost = "STL-REV" + UUID.randomUUID().toString().substring(0, 6);
        insertEntry("JE-UNSETTLE-" + ghost, 7_000);

        Map<String, Object> finding = findingOf(integrity(loginAdmin()), ghost);
        assertEquals("SETTLEMENT", finding.get("orderType"));
        assertEquals("ORPHAN_ENTRY", finding.get("issue"));
        assertEquals(7_000, ((Number) finding.get("actualAmountMinor")).longValue());
    }

    /** 造一张已冲红的结算批次：出账之后再 POST 冲红。 */
    private String reversedBatch(long paidMinor, long refundMinor) {
        String batchId = settledBatch(paidMinor, refundMinor);
        ResponseEntity<Map> reversed =
                post(loginAdmin(), SETTLEMENTS + "/" + batchId + "/reverse", "{\"reason\":\"巡检用例冲红\"}");
        assertEquals(200, reversed.getStatusCode().value(), "冲红: " + reversed.getBody());
        return batchId;
    }

    /** 造一张已出账的结算批次：先收一笔、退一笔，再生成 → 确认 → 出账。 */
    private String settledBatch(long paidMinor, long refundMinor) {
        String payment = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null, unique("M"), Money.ofMinor(paidMinor, CNY), "结算链巡检", unique("IDEM")));
        payments.handleNotification("fake", "orderNo=" + payment + "&status=SUCCEEDED", Map.of());
        if (refundMinor > 0) {
            payments.refund(new PaymentApplicationService.RefundCommand(
                    null, payment, Money.ofMinor(refundMinor, CNY), unique("RIDEM"), "结算链巡检退款"));
        }

        String cookie = loginAdmin();
        ResponseEntity<Map> generated = post(
                cookie,
                SETTLEMENTS,
                "{\"merchantId\":\"MRC-DEFAULT\",\"currency\":\"CNY\",\"periodStart\":\"" + FROM + "\",\"periodEnd\":\""
                        + TO + "\"}");
        assertEquals(201, generated.getStatusCode().value(), "生成批次: " + generated.getBody());
        String batchId = (String) ((Map<String, Object>) generated.getBody().get("batch")).get("id");

        assertEquals(
                200,
                post(cookie, SETTLEMENTS + "/" + batchId + "/confirm", "")
                        .getStatusCode()
                        .value());
        assertEquals(
                200,
                post(cookie, SETTLEMENTS + "/" + batchId + "/settle", "")
                        .getStatusCode()
                        .value());
        return batchId;
    }

    private void insertEntry(String entryNo, long amountMinor) {
        jdbc.sql("INSERT INTO journal_entry (entry_no, occurred_at, created_at) VALUES (:entryNo, now(), now())")
                .param("entryNo", entryNo)
                .update();
        for (String direction : List.of("DEBIT", "CREDIT")) {
            jdbc.sql(
                            """
                            INSERT INTO journal_line (entry_no, account_code, direction, amount_minor, currency)
                            VALUES (:entryNo, :account, :direction, :amount, 'CNY')
                            """)
                    .param("entryNo", entryNo)
                    .param("account", "DEBIT".equals(direction) ? "2201" : "1101")
                    .param("direction", direction)
                    .param("amount", amountMinor)
                    .update();
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> findings(Map<String, Object> view) {
        return (List<Map<String, Object>>) view.get("findings");
    }

    private static Map<String, Object> findingOf(Map<String, Object> view, String orderId) {
        return findings(view).stream()
                .filter(row -> orderId.equals(row.get("orderId")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("差异里没有 " + orderId + "，实际: " + findings(view)));
    }

    private Map<String, Object> integrity(String cookie) {
        ResponseEntity<Map> response =
                rest.exchange(ENDPOINT + "?limit=200", HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value());
        return response.getBody();
    }

    private ResponseEntity<Map> post(String cookie, String path, String body) {
        HttpHeaders headers = headers(cookie);
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", csrfToken(cookie));
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
    }

    private String loginAdmin() {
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
        assertEquals(200, response.getStatusCode().value(), "登录应成功");
        return cookieHeader(cookies);
    }

    /** 已登录 Cookie 里带 XSRF-TOKEN，写操作要回填到请求头。 */
    private static String csrfToken(String cookie) {
        for (String part : cookie.split("; ")) {
            if (part.startsWith("XSRF-TOKEN=")) {
                return part.substring("XSRF-TOKEN=".length());
            }
        }
        throw new IllegalStateException("登录响应里没有 XSRF-TOKEN: " + cookie);
    }

    private static HttpHeaders headers(String cookie) {
        HttpHeaders headers = new HttpHeaders();
        if (cookie != null) {
            headers.add(HttpHeaders.COOKIE, cookie);
        }
        return headers;
    }

    private static void collectCookies(ResponseEntity<?> response, Map<String, String> cookies) {
        List<String> setCookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        if (setCookies == null) {
            return;
        }
        for (String raw : setCookies) {
            int eq = raw.indexOf('=');
            int semi = raw.indexOf(';');
            if (eq > 0) {
                cookies.put(raw.substring(0, eq), semi > eq ? raw.substring(eq + 1, semi) : raw.substring(eq + 1));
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
        int at = body.indexOf("\"" + field + "\"");
        int colon = body.indexOf(':', at);
        int start = body.indexOf('"', colon) + 1;
        int end = body.indexOf('"', start);
        return body.substring(start, end);
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
