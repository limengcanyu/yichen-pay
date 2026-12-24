package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import java.net.URI;
import java.util.ArrayList;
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
import org.springframework.web.util.UriComponentsBuilder;

/**
 * 巡检行的凭证下钻（ADR 0131）。
 *
 * <p>钉住五件事：批量取按凭证号升序返回、分录保持写入顺序且借贷合计由服务端算；{@code reversible}
 * 只对「人工凭证且未红冲」为真（与红冲接口的准入同一条规则）；未知单号安静返回空而不是 404；
 * 超过 50 张和空参数都是 400；未登录 401。
 *
 * <p>凭证一律直接写库：这批存量差异（双记、多补）走应用路径造不出来，理由同 ADR 0130。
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
class LedgerEntryLookupIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String ENTRIES = "/api/console/ledger/entries";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("批量取两张凭证：按凭证号升序，分录保持写入顺序，借贷合计服务端算好")
    void returnsEntriesSortedWithLines() {
        String paymentId = insertSucceededPayment(19_900);
        String auto = "JE-PAY-" + paymentId;
        String manual = "JE-MANUAL-" + paymentId;
        insertEntry(auto, paymentId, 19_900);
        insertEntry(manual, paymentId, 19_900);

        // 故意倒序传：输出顺序只由 SQL 决定，不受入参影响
        List<Map<String, Object>> entries = entriesOf(manual + "," + auto);

        assertEquals(2, entries.size());
        assertEquals(manual, entries.get(0).get("entryNo"), "'JE-MANUAL-…' 字典序在 'JE-PAY-…' 之前");
        assertEquals(auto, entries.get(1).get("entryNo"));
        for (Map<String, Object> entry : entries) {
            assertEquals(19_900L, minor(entry, "debitMinor"));
            assertEquals(19_900L, minor(entry, "creditMinor"));
            assertEquals("CNY", entry.get("currency"));
            assertNotNull(entry.get("occurredAt"));
            assertEquals(paymentId, entry.get("subjectNo"), "subjectNo 原样带出，前端据此回链单据");
            List<Map<String, Object>> lines = linesOf(entry);
            assertEquals(2, lines.size(), "一张凭证两条分录");
            assertEquals("DEBIT", lines.get(0).get("direction"), "写入顺序是借在前、贷在后");
            assertEquals("CREDIT", lines.get(1).get("direction"));
            assertEquals("1101", lines.get(0).get("accountCode"));
            assertEquals("2201", lines.get(1).get("accountCode"));
            assertEquals(19_900L, minor(lines.get(0), "amountMinor"));
            assertNotNull(lines.get(0).get("accountName"), "科目名在服务端补，前端不维护科目表");
        }
    }

    @Test
    @DisplayName("reversible 只对「人工凭证且未红冲」为真")
    void reversibleOnlyForUnreversedManualEntry() {
        String paymentId = insertSucceededPayment(19_900);
        String auto = "JE-PAY-" + paymentId;
        String openManual = "JE-MANUAL-" + paymentId;
        String reversedManual = "JE-MANUAL-" + paymentId + "#2";
        insertEntry(auto, paymentId, 19_900);
        insertEntry(openManual, paymentId, 19_900);
        insertEntry(reversedManual, paymentId, 19_900);
        insertEntry("JE-REVERSAL-" + reversedManual, paymentId, 19_900);

        List<Map<String, Object>> entries = entriesOf(auto + "," + openManual + "," + reversedManual);
        assertEquals(3, entries.size());

        Map<String, Object> autoEntry = byNo(entries, auto);
        Map<String, Object> openEntry = byNo(entries, openManual);
        Map<String, Object> reversedEntry = byNo(entries, reversedManual);

        assertFalse((Boolean) autoEntry.get("reversible"), "自动凭证是回调事实，不能从控制台红冲");
        assertFalse((Boolean) autoEntry.get("reversed"));
        assertTrue((Boolean) openEntry.get("reversible"));
        assertFalse((Boolean) openEntry.get("reversed"));
        assertTrue((Boolean) reversedEntry.get("reversed"));
        assertFalse((Boolean) reversedEntry.get("reversible"), "已经冲过的不能再冲");
    }

    @Test
    @DisplayName("未知凭证号安静返回空：巡检行里出现脏号不该把整页打成 500")
    void unknownEntryNoReturnsEmpty() {
        String paymentId = insertSucceededPayment(19_900);
        insertEntry("JE-PAY-" + paymentId, paymentId, 19_900);

        List<Map<String, Object>> entries = entriesOf("JE-PAY-" + paymentId + ",JE-NOT-EXIST");
        assertEquals(1, entries.size());
        assertEquals("JE-PAY-" + paymentId, entries.get(0).get("entryNo"));
    }

    @Test
    @DisplayName("重复传同一凭证号只返回一次")
    void duplicateParamIsDeduped() {
        String paymentId = insertSucceededPayment(19_900);
        String auto = "JE-PAY-" + paymentId;
        insertEntry(auto, paymentId, 19_900);

        assertEquals(1, entriesOf(auto + "," + auto + "," + auto).size());
    }

    @Test
    @DisplayName("超过 50 张与空参数都是 400")
    void tooManyOrEmptyIsBadRequest() {
        Session session = login();

        List<String> tooMany = new ArrayList<>();
        for (int i = 0; i < 51; i++) {
            tooMany.add("JE-FAKE-" + i);
        }
        assertEquals(
                400,
                get(ENTRIES + "?entryNos=" + String.join(",", tooMany), session)
                        .getStatusCode()
                        .value());
        assertEquals(400, get(ENTRIES + "?entryNos=", session).getStatusCode().value(), "空串要落到用例校验而不是静默返回全量");
        assertEquals(
                400, get(ENTRIES + "?entryNos=+,+", session).getStatusCode().value());
    }

    @Test
    @DisplayName("未登录读取凭证返回 401")
    void anonymousIsUnauthorized() {
        Session session = new Session(null);
        assertEquals(
                401,
                get(ENTRIES + "?entryNos=JE-PAY-X", session).getStatusCode().value());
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
        String orderNo = "PO-M84-2-" + UUID.randomUUID();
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

    /**
     * 凭证号里有 {@code #}（补账重补序号，{@code MANUAL_ENTRY_SEQUENCE_SEPARATOR}），直接拼进
     * query string 会被当成 fragment 分隔符，{@code #} 之后的号全丢；也不能自己先编码再交给
     * RestTemplate 的字符串重载——它会把 {@code %} 再编一次。用 {@link URI} 提交才是编一次的语义。
     */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> entriesOf(String entryNos) {
        return (List<Map<String, Object>>) getJson(entriesUri(entryNos)).get("entries");
    }

    private URI entriesUri(String entryNos) {
        return UriComponentsBuilder.fromPath(ENTRIES)
                .queryParam("entryNos", entryNos)
                .build()
                .encode()
                .toUri();
    }

    private Map<String, Object> byNo(List<Map<String, Object>> entries, String entryNo) {
        return entries.stream()
                .filter(entry -> entryNo.equals(entry.get("entryNo")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("没取回 " + entryNo));
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> linesOf(Map<String, Object> entry) {
        return (List<Map<String, Object>>) entry.get("lines");
    }

    private long minor(Map<String, Object> row, String field) {
        return ((Number) row.get(field)).longValue();
    }

    private ResponseEntity<Map> get(String url, Session session) {
        HttpHeaders headers = new HttpHeaders();
        if (session.cookieHeader() != null) {
            headers.add(HttpHeaders.COOKIE, session.cookieHeader());
        }
        return rest.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), Map.class);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getJson(URI uri) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, login().cookieHeader());
        ResponseEntity<Map> response = rest.exchange(uri, HttpMethod.GET, new HttpEntity<>(headers), Map.class);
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
