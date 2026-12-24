package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import io.github.rock.yichen.pay.core.port.LedgerPort;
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
 * 结算凭证纳入 {@code subject_no}（ADR 0132）。
 *
 * <p>钉住两件事：结算出账与结算冲红的凭证现在都带批次号，所以
 * {@link LedgerPort#findEntryNosBySubject} 对结算批次也能回答「这个批次记过哪几张凭证」；
 * 孤儿扫描的结算两支优先读这一列，列空时才回退去剥凭证号——回退分支留给历史行与异常写入。</p>
 *
 * <p>孤儿用例全部直接写 {@code journal_entry}：要测的正是「有人绕过应用写库」或「批次被删」之后的账，
 * 走应用路径反而造不出孤儿。</p>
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
class SettlementEntrySubjectIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String INTEGRITY = "/api/console/billing/ledger-integrity";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private LedgerPort ledger;

    @Test
    @DisplayName("按批次号取家族：出账与冲红两张凭证都能取回")
    void findsBothSettlementEntriesByBatch() {
        String batchId = "STL-" + UUID.randomUUID();
        insertEntry("JE-SETTLE-" + batchId, batchId, 6_000);
        insertEntry("JE-UNSETTLE-" + batchId, batchId, 6_000);

        List<String> family = ledger.findEntryNosBySubject(batchId);

        assertEquals(List.of("JE-SETTLE-" + batchId, "JE-UNSETTLE-" + batchId), family, "结算批次也算凭证归属的单据，家族里应当一正一反两张");
    }

    @Test
    @DisplayName("出账孤儿：单号取 subject_no，不靠剥凭证号")
    void settlementOrphanUsesSubjectColumn() {
        String batchId = "STL-CALC-" + UUID.randomUUID();
        // 凭证号里的批次号与列上的故意不一致：只有「列优先」的实现才会报 STL-CALC，剥号实现会报 STL-SUB
        insertEntry("JE-SETTLE-STL-SUB-" + UUID.randomUUID(), batchId, 9_000);

        Map<String, Object> finding = onlyFinding(getJson(INTEGRITY + "?limit=50"));

        assertEquals("ORPHAN_ENTRY", finding.get("issue"));
        assertEquals("SETTLEMENT", finding.get("orderType"));
        assertEquals(batchId, finding.get("orderId"), "单号必须取 subject_no");
    }

    @Test
    @DisplayName("冲红孤儿：同样取 subject_no")
    void settlementReversalOrphanUsesSubjectColumn() {
        String batchId = "STL-REV-" + UUID.randomUUID();
        insertEntry("JE-UNSETTLE-STL-SUB-" + UUID.randomUUID(), batchId, 4_000);

        Map<String, Object> finding = onlyFinding(getJson(INTEGRITY + "?limit=50"));

        assertEquals("SETTLEMENT", finding.get("orderType"), "冲红与出账同属结算链，运营看到的是同一个批次");
        assertEquals(batchId, finding.get("orderId"));
        assertEquals(4_000L, minor(finding, "actualAmountMinor"), "冲红凭证的借方是渠道应收，金额照记");
    }

    @Test
    @DisplayName("列空回退：老凭证没有 subject_no 也要能剥出批次号")
    void settlementOrphanFallsBackToEntryNo() {
        String batchId = "STL-LEGACY-" + UUID.randomUUID();
        insertEntryWithoutSubject("JE-SETTLE-" + batchId, 7_000);

        Map<String, Object> finding = onlyFinding(getJson(INTEGRITY + "?limit=50"));

        assertEquals(batchId, finding.get("orderId"), "V37 之前的存量行靠 substring 兜底，不能因为列空就丢差异");
        assertEquals(7_000L, minor(finding, "actualAmountMinor"));
    }

    @Test
    @DisplayName("批次还在：结算凭证不算孤儿")
    void settlementEntryOfExistingBatchIsNotOrphan() {
        String batchId = "STL-" + UUID.randomUUID();
        insertSettlementBatch(batchId);
        insertEntry("JE-SETTLE-" + batchId, batchId, 5_000);

        Map<String, Object> view = getJson(INTEGRITY + "?limit=50");

        assertEquals(0, ((Number) view.get("totalFindings")).intValue(), "批次认领了这张凭证，账上有主");
        assertTrue(((Number) view.get("checkedEntries")).intValue() >= 1, "凭证确实进了扫描");
    }

    // ---- 构造与断言辅助 ----

    /** 直接写一张平衡的凭证：借方 1101、贷方 2201，并显式给 subject_no。 */
    private void insertEntry(String entryNo, String subjectNo, long amountMinor) {
        insertHead(entryNo, subjectNo);
        insertLines(entryNo, amountMinor);
    }

    /** 不带 subject_no 的凭证，模拟 ADR 0132 之前留下的存量行。 */
    private void insertEntryWithoutSubject(String entryNo, long amountMinor) {
        insertHead(entryNo, null);
        insertLines(entryNo, amountMinor);
    }

    private void insertHead(String entryNo, String subjectNo) {
        if (subjectNo == null) {
            jdbc.sql(
                            """
                            INSERT INTO journal_entry (entry_no, subject_no, occurred_at, created_at)
                            VALUES (:entryNo, NULL, now(), now())
                            """)
                    .param("entryNo", entryNo)
                    .update();
            return;
        }
        jdbc.sql(
                        """
                        INSERT INTO journal_entry (entry_no, subject_no, occurred_at, created_at)
                        VALUES (:entryNo, :subjectNo, now(), now())
                        """)
                .param("entryNo", entryNo)
                .param("subjectNo", subjectNo)
                .update();
    }

    private void insertLines(String entryNo, long amountMinor) {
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

    /** 只插批次行：孤儿扫描的结算支按 {@code sb.id} 认领凭证，只要有这一行就不算孤儿。 */
    private void insertSettlementBatch(String batchId) {
        jdbc.sql(
                        """
                        INSERT INTO settlement_batch (id, merchant_id, currency, period_start, period_end,
                                                     paid_minor, refunded_minor, item_count, status,
                                                     created_at, updated_at, version)
                        VALUES (:id, 'MRC-DEFAULT', 'CNY', current_date - 2, current_date - 1,
                                5_000, 0, 1, 'CONFIRMED', now(), now(), 0)
                        """)
                .param("id", batchId)
                .update();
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
        String cookie = loginAdmin();
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, cookie);
        ResponseEntity<Map> response = (ResponseEntity<Map>)
                (ResponseEntity<?>) rest.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), Map.class);
        assertEquals(200, response.getStatusCode().value());
        return response.getBody();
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
