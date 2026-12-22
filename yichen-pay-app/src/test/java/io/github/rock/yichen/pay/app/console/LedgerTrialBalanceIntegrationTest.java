package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.rock.yichen.pay.app.AbstractPostgresIntegrationTest;
import io.github.rock.yichen.pay.app.PaymentApplicationService;
import io.github.rock.yichen.pay.core.money.Money;
import io.github.rock.yichen.pay.ledger.PaymentPosting;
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
 * 全账试算平衡（ADR 0090）：全表聚合不受巡检窗口限制，按币种校验借贷相等，并给出科目净额。
 *
 * <p>基类每个测试方法前清空全部业务表，因此可以对全表聚合结果做绝对断言。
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
class LedgerTrialBalanceIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final String ENDPOINT = "/api/console/billing/ledger-trial-balance";
    private static final String INTEGRITY_ENDPOINT = "/api/console/billing/ledger-integrity";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private PaymentApplicationService payments;

    @Autowired
    private JdbcClient jdbc;

    @Test
    @DisplayName("空账时全表零值，没有任何科目与不平凭证")
    void reportsEmptyLedger() {
        Map<String, Object> view = getJson(ENDPOINT, login());
        assertEquals(0, ((Number) view.get("checkedEntries")).intValue());
        assertEquals(0, ((Number) view.get("checkedLines")).intValue());
        assertEquals(0, ((Number) view.get("imbalancedEntries")).intValue());
        assertTrue(((List<Object>) view.get("totals")).isEmpty());
        assertTrue(((List<Object>) view.get("imbalances")).isEmpty());
        assertTrue(((List<Object>) view.get("accounts")).isEmpty());
    }

    @Test
    @DisplayName("支付加退款后全表借贷相等，科目净额互为相反数")
    void balancesAndShowsAccountNet() {
        String paymentId = paidPayment(10_000);
        refund(paymentId, 4_000);

        Map<String, Object> view = getJson(ENDPOINT, login());
        assertEquals(2, ((Number) view.get("checkedEntries")).intValue());
        assertEquals(4, ((Number) view.get("checkedLines")).intValue());
        assertEquals(0, ((Number) view.get("imbalancedEntries")).intValue());
        assertTrue(((List<Object>) view.get("imbalances")).isEmpty());

        List<Map<String, Object>> totals = (List<Map<String, Object>>) view.get("totals");
        assertEquals(1, totals.size());
        assertEquals("CNY", totals.get(0).get("currency"));
        assertEquals(14_000L, ((Number) totals.get(0).get("debitMinor")).longValue());
        assertEquals(14_000L, ((Number) totals.get(0).get("creditMinor")).longValue());
        assertEquals(0L, ((Number) totals.get(0).get("differenceMinor")).longValue());

        List<Map<String, Object>> accounts = (List<Map<String, Object>>) view.get("accounts");
        assertEquals(2, accounts.size());
        Map<String, Object> receivable = accounts.get(0);
        assertEquals("1101", receivable.get("accountCode"));
        assertEquals("渠道应收", receivable.get("accountName"));
        assertEquals(10_000L, ((Number) receivable.get("debitMinor")).longValue());
        assertEquals(4_000L, ((Number) receivable.get("creditMinor")).longValue());
        assertEquals(6_000L, ((Number) receivable.get("netMinor")).longValue());
        Map<String, Object> payable = accounts.get(1);
        assertEquals("2201", payable.get("accountCode"));
        assertEquals("商户待结算", payable.get("accountName"));
        assertEquals(-6_000L, ((Number) payable.get("netMinor")).longValue());
    }

    @Test
    @DisplayName("删掉贷方分录后全表不平衡，明细列出该凭证且金额差等于单边金额")
    void detectsSingleSidedEntry() {
        String paymentId = paidPayment(10_000);
        String entryNo = PaymentPosting.PAYMENT_ENTRY_PREFIX + paymentId;
        jdbc.sql("DELETE FROM journal_line WHERE entry_no = :no AND direction = 'CREDIT'")
                .param("no", entryNo)
                .update();

        Map<String, Object> view = getJson(ENDPOINT, login());
        assertEquals(1, ((Number) view.get("imbalancedEntries")).intValue());

        List<Map<String, Object>> totals = (List<Map<String, Object>>) view.get("totals");
        assertEquals(10_000L, ((Number) totals.get(0).get("debitMinor")).longValue());
        assertEquals(0L, ((Number) totals.get(0).get("creditMinor")).longValue());
        assertEquals(10_000L, ((Number) totals.get(0).get("differenceMinor")).longValue());

        List<Map<String, Object>> imbalances = (List<Map<String, Object>>) view.get("imbalances");
        assertEquals(1, imbalances.size());
        assertEquals(entryNo, imbalances.get(0).get("entryNo"));
        assertEquals(10_000L, ((Number) imbalances.get(0).get("debitMinor")).longValue());
        assertEquals(0L, ((Number) imbalances.get(0).get("creditMinor")).longValue());
    }

    @Test
    @DisplayName("窗口外的坏凭证逐笔巡检看不到，试算平衡能看到")
    void seesImbalanceOutsideIntegrityWindow() {
        String olderPayment = paidPayment(10_000);
        paidPayment(20_000);
        // 让较新那笔排到前面：occurred_at 相同的情况下按凭证号排序不可靠，显式错开时间
        jdbc.sql("UPDATE journal_entry SET occurred_at = now() - interval '2 days' WHERE entry_no = :no")
                .param("no", PaymentPosting.PAYMENT_ENTRY_PREFIX + olderPayment)
                .update();
        jdbc.sql("DELETE FROM journal_line WHERE entry_no = :no AND direction = 'CREDIT'")
                .param("no", PaymentPosting.PAYMENT_ENTRY_PREFIX + olderPayment)
                .update();

        String cookie = login();
        Map<String, Object> integrity = getJson(INTEGRITY_ENDPOINT + "?limit=1", cookie);
        assertEquals(1, ((Number) integrity.get("checkedPayments")).intValue(), "窗口只扫最近一笔");
        assertEquals(0, ((Number) integrity.get("totalFindings")).intValue(), "坏凭证不在窗口内");

        Map<String, Object> view = getJson(ENDPOINT, cookie);
        List<Map<String, Object>> imbalances = (List<Map<String, Object>>) view.get("imbalances");
        assertEquals(1, ((Number) view.get("imbalancedEntries")).intValue());
        assertEquals(
                PaymentPosting.PAYMENT_ENTRY_PREFIX + olderPayment,
                imbalances.get(0).get("entryNo"));
    }

    @Test
    @DisplayName("同名科目按币种分行，未知科目没有中文名")
    void keepsCurrenciesApartAndToleratesUnknownAccount() {
        paidPayment(10_000);
        jdbc.sql("INSERT INTO journal_entry (entry_no, occurred_at, created_at) VALUES ('JE-MANUAL-1', now(), now())")
                .update();
        jdbc.sql("INSERT INTO journal_line (entry_no, account_code, direction, amount_minor, currency) "
                        + "VALUES ('JE-MANUAL-1', '9999', 'DEBIT', 500, 'CNY')")
                .update();

        Map<String, Object> view = getJson(ENDPOINT, login());
        List<Map<String, Object>> accounts = (List<Map<String, Object>>) view.get("accounts");
        Map<String, Object> unknown = accounts.stream()
                .filter(row -> "9999".equals(row.get("accountCode")))
                .findFirst()
                .orElseThrow();
        assertNull(unknown.get("accountName"));
        assertEquals(500L, ((Number) unknown.get("netMinor")).longValue());
        assertFalse(accounts.stream()
                .anyMatch(row -> "1101".equals(row.get("accountCode")) && !"CNY".equals(row.get("currency"))));
    }

    @Test
    @DisplayName("未登录访问试算平衡返回 401，与巡检同权限")
    void rejectsAnonymous() {
        ResponseEntity<String> response =
                rest.exchange(ENDPOINT, HttpMethod.GET, new HttpEntity<>(new HttpHeaders()), String.class);
        assertEquals(401, response.getStatusCode().value());
    }

    private String paidPayment(long amountMinor) {
        String id = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null, unique("M"), Money.ofMinor(amountMinor, CNY), "试算平衡测试", unique("IDEM")));
        payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        return id;
    }

    private void refund(String paymentId, long amountMinor) {
        payments.refund(new PaymentApplicationService.RefundCommand(
                null, paymentId, Money.ofMinor(amountMinor, CNY), unique("RIDEM"), "试算平衡退款"));
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private Map<String, Object> getJson(String path, String cookie) {
        ResponseEntity<Map> response =
                rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value(), "读取试算平衡应成功");
        return response.getBody();
    }

    private String login() {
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
        assertEquals(200, response.getStatusCode().value(), "管理员应能登录");
        return cookieHeader(cookies);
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
        String needle = "\"" + field + "\":\"";
        int start = body.indexOf(needle);
        if (start < 0) {
            return "";
        }
        int from = start + needle.length();
        return body.substring(from, body.indexOf('"', from));
    }

    private static HttpHeaders headers(String cookie) {
        HttpHeaders headers = new HttpHeaders();
        if (cookie != null && !cookie.isBlank()) {
            headers.add(HttpHeaders.COOKIE, cookie);
        }
        return headers;
    }
}
