package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 结算批次（ADR 0092）：从账本按「商户 + 币种 + 业务日区间」汇总成单据。
 *
 * <p>本步骤只单据化，不动钱：断言里不出现凭证、{@code 2201} 余额也不变。重点在三件事——
 * 明细逐笔可追溯、同一凭证不能被两份生效批次占用（作废后释放）、商户只看自己的。</p>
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
class SettlementBatchIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final String ENDPOINT = "/api/console/settlements";
    private static final String PASSWORD = "merchant-pass";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /** 区间两侧各放宽一天：用例只关心「落在里面/外面」，不该被测试恰好在午夜跑而误判。 */
    private static final LocalDate FROM = LocalDate.now(ZONE).minusDays(1);

    private static final LocalDate TO = LocalDate.now(ZONE).plusDays(1);

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private PaymentApplicationService payments;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("按区间汇总成 DRAFT 批次，逐条凭证落明细")
    void generatesDraftBatchWithItems() {
        String first = paidPayment(10_000);
        paidPayment(25_000);
        refund(first, 4_000);

        ResponseEntity<Map> response = generate(loginAdmin(), "MRC-DEFAULT", "CNY", FROM, TO);
        assertEquals(201, response.getStatusCode().value());

        Map<String, Object> body = response.getBody();
        Map<String, Object> batch = (Map<String, Object>) body.get("batch");
        assertEquals("DRAFT", batch.get("status"));
        assertEquals("MRC-DEFAULT", batch.get("merchantId"));
        assertEquals("默认商户", batch.get("merchantName"));
        assertEquals("CNY", batch.get("currency"));
        assertEquals(35_000L, ((Number) batch.get("paidMinor")).longValue());
        assertEquals(4_000L, ((Number) batch.get("refundedMinor")).longValue());
        assertEquals(31_000L, ((Number) batch.get("netMinor")).longValue());
        assertEquals(3, ((Number) batch.get("itemCount")).intValue());
        assertEquals(FROM.toString(), batch.get("periodStart"));

        List<Map<String, Object>> items = (List<Map<String, Object>>) body.get("items");
        assertEquals(3, items.size());
        assertEquals(
                2, items.stream().filter(i -> "PAYMENT".equals(i.get("kind"))).count());
        assertEquals(
                1, items.stream().filter(i -> "REFUND".equals(i.get("kind"))).count());
        assertTrue(items.stream().anyMatch(i -> ("JE-PAY-" + first).equals(i.get("entryNo"))));
    }

    @Test
    @DisplayName("区间内没有凭证时拒绝生成；同一区间不能重复生成")
    void rejectsEmptyAndDuplicatePeriod() {
        ResponseEntity<Map> empty = generate(
                loginAdmin(),
                "MRC-DEFAULT",
                "CNY",
                LocalDate.now(ZONE).minusDays(30),
                LocalDate.now(ZONE).minusDays(20));
        assertEquals(409, empty.getStatusCode().value());

        paidPayment(10_000);
        String cookie = loginAdmin();
        assertEquals(
                201,
                generate(cookie, "MRC-DEFAULT", "CNY", FROM, TO).getStatusCode().value());
        ResponseEntity<Map> duplicate = generate(cookie, "MRC-DEFAULT", "CNY", FROM, TO);
        assertEquals(409, duplicate.getStatusCode().value(), "重复生成必须拒绝，不能静默跳过");
    }

    @Test
    @DisplayName("净额可以为负：本期只发生退款时如实记负")
    void allowsNegativeNet() {
        String payment = paidPayment(10_000);
        refund(payment, 4_000);
        // 把钱挪到十天前：本期只剩退款
        jdbc.sql("UPDATE journal_entry SET occurred_at = now() - interval '10 days' WHERE entry_no = :entryNo")
                .param("entryNo", "JE-PAY-" + payment)
                .update();

        ResponseEntity<Map> response = generate(loginAdmin(), "MRC-DEFAULT", "CNY", FROM, TO);
        assertEquals(201, response.getStatusCode().value());
        Map<String, Object> batch = (Map<String, Object>) response.getBody().get("batch");
        assertEquals(0L, ((Number) batch.get("paidMinor")).longValue());
        assertEquals(-4_000L, ((Number) batch.get("netMinor")).longValue());
    }

    @Test
    @DisplayName("确认后状态为 CONFIRMED，重复确认是非法迁移")
    void confirmsOnlyOnce() {
        paidPayment(10_000);
        String cookie = loginAdmin();
        String batchId = batchId(generate(cookie, "MRC-DEFAULT", "CNY", FROM, TO));

        ResponseEntity<Map> confirm = post(cookie, ENDPOINT + "/" + batchId + "/confirm", "");
        assertEquals(200, confirm.getStatusCode().value());
        assertEquals("CONFIRMED", confirm.getBody().get("status"));

        assertEquals(
                400,
                post(cookie, ENDPOINT + "/" + batchId + "/confirm", "")
                        .getStatusCode()
                        .value());
    }

    @Test
    @DisplayName("作废保留明细但释放凭证，可以重新生成；作废必须给原因")
    void voidReleasesVouchers() {
        paidPayment(10_000);
        String cookie = loginAdmin();
        String first = batchId(generate(cookie, "MRC-DEFAULT", "CNY", FROM, TO));

        ResponseEntity<Map> withoutReason = post(cookie, ENDPOINT + "/" + first + "/void", "{\"reason\":\" \"}");
        assertEquals(400, withoutReason.getStatusCode().value(), "作废原因必填");

        ResponseEntity<Map> voided = post(cookie, ENDPOINT + "/" + first + "/void", "{\"reason\":\"区间选错\"}");
        assertEquals(200, voided.getStatusCode().value());
        assertEquals("VOID", voided.getBody().get("status"));
        assertEquals("区间选错", voided.getBody().get("voidReason"));

        ResponseEntity<Map> rebuilt = generate(cookie, "MRC-DEFAULT", "CNY", FROM, TO);
        assertEquals(201, rebuilt.getStatusCode().value(), "作废后凭证应被释放");
        assertNotEquals(first, batchId(rebuilt));

        // 旧批次仍在列表里，明细也还在：作废是状态，不是删除
        ResponseEntity<Map> detail =
                rest.exchange(ENDPOINT + "/" + first, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, detail.getStatusCode().value());
        assertEquals(1, ((List<Map<String, Object>>) detail.getBody().get("items")).size());
    }

    @Test
    @DisplayName("商户用户只看本商户批次，越权 404，且不能生成批次")
    void scopesByMerchant() {
        paidPayment(10_000);
        String adminCookie = loginAdmin();
        String batchId = batchId(generate(adminCookie, "MRC-DEFAULT", "CNY", FROM, TO));

        seedMerchant("MRC-OTHER", "另一个商户");
        String otherCookie = loginMerchant("MRC-OTHER", "other-user");

        ResponseEntity<String> list =
                rest.exchange(ENDPOINT, HttpMethod.GET, new HttpEntity<>(headers(otherCookie)), String.class);
        assertEquals(200, list.getStatusCode().value(), "商户用户应能读本商户批次，实际响应: " + list.getBody());
        assertEquals("[]", list.getBody(), "别的商户的批次不该出现在本商户列表里");

        ResponseEntity<Map> detail = rest.exchange(
                ENDPOINT + "/" + batchId, HttpMethod.GET, new HttpEntity<>(headers(otherCookie)), Map.class);
        assertEquals(404, detail.getStatusCode().value());

        assertEquals(
                404,
                post(otherCookie, ENDPOINT + "/" + batchId + "/confirm", "")
                        .getStatusCode()
                        .value());

        ResponseEntity<Map> generate = generate(otherCookie, "MRC-OTHER", "CNY", FROM, TO);
        assertEquals(403, generate.getStatusCode().value(), "生成批次是运营动作，商户用户不允许");
    }

    @Test
    @DisplayName("未登录访问结算批次返回 401")
    void rejectsAnonymous() {
        ResponseEntity<String> response =
                rest.exchange(ENDPOINT, HttpMethod.GET, new HttpEntity<>(new HttpHeaders()), String.class);
        assertEquals(401, response.getStatusCode().value());
        assertFalse(response.getBody() == null || response.getBody().isBlank());
    }

    private ResponseEntity<Map> generate(
            String cookie, String merchantId, String currency, LocalDate from, LocalDate to) {
        String body = "{\"merchantId\":\"" + merchantId + "\",\"currency\":\"" + currency + "\",\"periodStart\":\""
                + from + "\",\"periodEnd\":\"" + to + "\"}";
        return post(cookie, ENDPOINT, body);
    }

    private ResponseEntity<Map> post(String cookie, String path, String body) {
        HttpHeaders headers = headers(cookie);
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("X-XSRF-TOKEN", csrfToken(cookie));
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
    }

    private static String batchId(ResponseEntity<Map> response) {
        assertEquals(201, response.getStatusCode().value());
        return (String) ((Map<String, Object>) response.getBody().get("batch")).get("id");
    }

    private String paidPayment(long amountMinor) {
        String id = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null, unique("M"), Money.ofMinor(amountMinor, CNY), "结算批次测试", unique("IDEM")));
        payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        return id;
    }

    private void refund(String paymentId, long amountMinor) {
        payments.refund(new PaymentApplicationService.RefundCommand(
                null, paymentId, Money.ofMinor(amountMinor, CNY), unique("RIDEM"), "结算批次退款"));
    }

    private void seedMerchant(String id, String name) {
        jdbc.sql(
                        """
                        INSERT INTO merchant (id, code, name, status, created_at, updated_at)
                        VALUES (:id, :code, :name, 'ACTIVE', now(), now())
                        """)
                .param("id", id)
                .param("code", id.toLowerCase())
                .param("name", name)
                .update();
    }

    private String loginMerchant(String merchantId, String username) {
        jdbc.sql(
                        """
                        INSERT INTO app_user (id, merchant_id, username, password_hash, role, enabled,
                                              created_at, updated_at)
                        VALUES (:id, :merchantId, :username, :passwordHash, 'MERCHANT_USER', true, now(), now())
                        """)
                .param("id", "USR-" + UUID.randomUUID())
                .param("merchantId", merchantId)
                .param("username", username)
                .param("passwordHash", passwordEncoder.encode(PASSWORD))
                .update();
        return login(username, PASSWORD);
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private String loginAdmin() {
        return login("admin", "admin-pass");
    }

    private String login(String username, String password) {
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
        assertEquals(200, response.getStatusCode().value(), "登录应成功: " + username);
        return cookieHeader(cookies);
    }

    /** 已登录的 Cookie 里带 XSRF-TOKEN，写操作要回填到请求头。 */
    private static String csrfToken(String cookie) {
        for (String part : cookie.split("; ")) {
            if (part.startsWith("XSRF-TOKEN=")) {
                return part.substring("XSRF-TOKEN=".length());
            }
        }
        throw new IllegalStateException("登录响应里没有 XSRF-TOKEN: " + cookie);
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
        headers.add(HttpHeaders.COOKIE, cookie);
        return headers;
    }
}
