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
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 结算出账（ADR 0093）：{@code CONFIRMED → SETTLED}，写 {@code JE-SETTLE-<批次号>} 凭证。
 *
 * <p>这是账本第一次真实「往外走」，所以重点全在钱上：凭证借贷科目与金额对不对、
 * 商户待结算是否被扣减、重复出账会不会记两遍、负净额与净额为零怎么处理。
 * 打款本身不在本步骤——钱由运营线下划出，这里只登记资金流出。</p>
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
class SettlementPayoutIntegrationTest extends AbstractPostgresIntegrationTest {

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
    @DisplayName("出账写一张借 2201 / 贷 1101 的凭证，批次进入 SETTLED")
    void settleWritesPayoutEntry() {
        String payment = paidPayment(10_000);
        refund(payment, 4_000);
        String cookie = loginAdmin();
        String batchId = batchId(generate(cookie, "MRC-DEFAULT", "CNY", FROM, TO));
        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + batchId + "/confirm", "")
                        .getStatusCode()
                        .value());

        ResponseEntity<Map> settled = post(cookie, ENDPOINT + "/" + batchId + "/settle", "");
        assertEquals(200, settled.getStatusCode().value(), "已确认批次应能出账: " + settled.getBody());
        assertEquals("SETTLED", settled.getBody().get("status"));
        assertEquals("JE-SETTLE-" + batchId, settled.getBody().get("journalEntryNo"));
        assertTrue(settled.getBody().get("settledAt") != null);

        // 归属：结算凭证的 subject_no 就是批次号（ADR 0132），按单取家族不再依赖 settlement_batch 反查
        assertEquals(
                batchId,
                jdbc.sql("SELECT subject_no FROM journal_entry WHERE entry_no = :entryNo")
                        .param("entryNo", "JE-SETTLE-" + batchId)
                        .query(String.class)
                        .single(),
                "出账凭证必须带 subject_no");

        // 凭证本体：借 2201、贷 1101，金额都是净额 6_000
        List<Map<String, Object>> lines = jdbc.sql(
                        """
                        SELECT account_code, direction, amount_minor, currency
                        FROM journal_line WHERE entry_no = :entryNo ORDER BY id
                        """)
                .param("entryNo", "JE-SETTLE-" + batchId)
                .query((rs, rowNum) -> Map.<String, Object>of(
                        "account", rs.getString("account_code"),
                        "direction", rs.getString("direction"),
                        "amount", rs.getLong("amount_minor"),
                        "currency", rs.getString("currency")))
                .list();
        assertEquals(2, lines.size(), "出账凭证只有两条分录");
        assertEquals("2201", lines.get(0).get("account"));
        assertEquals("DEBIT", lines.get(0).get("direction"));
        assertEquals(6_000L, lines.get(0).get("amount"));
        assertEquals("1101", lines.get(1).get("account"));
        assertEquals("CREDIT", lines.get(1).get("direction"));
        assertEquals(6_000L, lines.get(1).get("amount"));

        // 商户待结算被扣掉：收款 10_000 - 退款 4_000 - 已出账 6_000 = 0
        Map<String, Object> row = merchantBalanceRow(cookie, "MRC-DEFAULT");
        assertEquals(6_000L, ((Number) row.get("settledMinor")).longValue());
        assertEquals(0L, ((Number) row.get("payableMinor")).longValue(), "出账后待结算必须归零");
    }

    @Test
    @DisplayName("未确认的批次不能出账；已出账不能重复出账")
    void rejectsDraftAndRepeatedSettle() {
        paidPayment(10_000);
        String cookie = loginAdmin();
        String batchId = batchId(generate(cookie, "MRC-DEFAULT", "CNY", FROM, TO));

        assertEquals(
                409,
                post(cookie, ENDPOINT + "/" + batchId + "/settle", "")
                        .getStatusCode()
                        .value(),
                "DRAFT 直接出账等于跳过确认");

        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + batchId + "/confirm", "")
                        .getStatusCode()
                        .value());
        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + batchId + "/settle", "")
                        .getStatusCode()
                        .value());
        assertEquals(
                409,
                post(cookie, ENDPOINT + "/" + batchId + "/settle", "")
                        .getStatusCode()
                        .value(),
                "重复出账必须拒绝");

        Integer entries = jdbc.sql("SELECT count(*) FROM journal_entry WHERE entry_no = :entryNo")
                .param("entryNo", "JE-SETTLE-" + batchId)
                .query(Integer.class)
                .single();
        assertEquals(1, entries, "同一批次只能有一张结算凭证");
    }

    @Test
    @DisplayName("负净额拒绝出账，批次留在 CONFIRMED 且不产生凭证")
    void rejectsNegativeNet() {
        String payment = paidPayment(10_000);
        refund(payment, 4_000);
        jdbc.sql("UPDATE journal_entry SET occurred_at = now() - interval '10 days' WHERE entry_no = :entryNo")
                .param("entryNo", "JE-PAY-" + payment)
                .update();

        String cookie = loginAdmin();
        String batchId = batchId(generate(cookie, "MRC-DEFAULT", "CNY", FROM, TO));
        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + batchId + "/confirm", "")
                        .getStatusCode()
                        .value());

        ResponseEntity<Map> rejected = post(cookie, ENDPOINT + "/" + batchId + "/settle", "");
        assertEquals(409, rejected.getStatusCode().value(), "商户倒欠平台不能靠出账解决");

        Integer entries = jdbc.sql("SELECT count(*) FROM journal_entry WHERE entry_no = :entryNo")
                .param("entryNo", "JE-SETTLE-" + batchId)
                .query(Integer.class)
                .single();
        assertEquals(0, entries);

        ResponseEntity<Map> detail =
                rest.exchange(ENDPOINT + "/" + batchId, HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(
                "CONFIRMED",
                ((Map<String, Object>) detail.getBody().get("batch")).get("status"),
                "拒绝出账不能改状态，运营才有机会人工处理");
    }

    @Test
    @DisplayName("净额为零可以出账，但不产生凭证")
    void settlesZeroNetWithoutEntry() {
        String payment = paidPayment(10_000);
        refund(payment, 10_000);
        String cookie = loginAdmin();
        String batchId = batchId(generate(cookie, "MRC-DEFAULT", "CNY", FROM, TO));
        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + batchId + "/confirm", "")
                        .getStatusCode()
                        .value());

        ResponseEntity<Map> settled = post(cookie, ENDPOINT + "/" + batchId + "/settle", "");
        assertEquals(200, settled.getStatusCode().value());
        assertEquals("SETTLED", settled.getBody().get("status"));
        assertEquals(null, settled.getBody().get("journalEntryNo"), "零金额分录不合法，绝不能写凭证");

        Integer entries = jdbc.sql("SELECT count(*) FROM journal_entry WHERE entry_no = :entryNo")
                .param("entryNo", "JE-SETTLE-" + batchId)
                .query(Integer.class)
                .single();
        assertEquals(0, entries);
    }

    @Test
    @DisplayName("出账只给平台管理员；商户用户 403，未登录 401")
    void restrictsSettleToPlatformAdmin() {
        paidPayment(10_000);
        String adminCookie = loginAdmin();
        String batchId = batchId(generate(adminCookie, "MRC-DEFAULT", "CNY", FROM, TO));
        assertEquals(
                200,
                post(adminCookie, ENDPOINT + "/" + batchId + "/confirm", "")
                        .getStatusCode()
                        .value());

        String merchantCookie = loginMerchant("MRC-DEFAULT", "settle-user");
        assertEquals(
                403,
                post(merchantCookie, ENDPOINT + "/" + batchId + "/settle", "")
                        .getStatusCode()
                        .value(),
                "确认可以自助，出账会动账本余额，必须比确认严一档");

        // 未登录也要先取 CSRF：否则 CSRF 过滤器先拦成 403，看不到 401 的真实语义
        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        headers.add("X-XSRF-TOKEN", jsonField(csrf.getBody(), "token"));
        ResponseEntity<String> anonymous = rest.exchange(
                ENDPOINT + "/" + batchId + "/settle", HttpMethod.POST, new HttpEntity<>("{}", headers), String.class);
        assertEquals(401, anonymous.getStatusCode().value());
    }

    /**
     * 取某个商户的待结算行：出账是否被算进净额，只有这张只读投影能直接看出来
     * （{@code payableMinor} 少扣已出账就会把同一笔钱结算两次）。
     */
    private Map<String, Object> merchantBalanceRow(String cookie, String merchantId) {
        ResponseEntity<Map> response = rest.exchange(
                "/api/console/billing/merchant-balances", HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value());
        List<Map<String, Object>> rows =
                (List<Map<String, Object>>) response.getBody().get("rows");
        return rows.stream()
                .filter(row -> merchantId.equals(row.get("merchantId")) && "CNY".equals(row.get("currency")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("净额投影里没有商户 " + merchantId + "，实际: " + rows));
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
