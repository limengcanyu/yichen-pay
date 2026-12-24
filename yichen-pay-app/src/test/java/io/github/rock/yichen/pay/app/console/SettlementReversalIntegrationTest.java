package io.github.rock.yichen.pay.app.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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
 * 结算冲红（ADR 0095）：{@code SETTLED → REVERSED}，写 {@code JE-UNSETTLE-<批次号>} 反向凭证。
 *
 * <p>冲红是出账之后唯一的纠错路径，所以用例盯着四件事：反向凭证是不是出账的镜像、商户待结算是否回到原值、
 * 冲红之后同区间能不能重新生成、以及权限是不是和出账一样严（它同样动钱）。</p>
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
class SettlementReversalIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final Currency CNY = Currency.getInstance("CNY");
    private static final String ENDPOINT = "/api/console/settlements";
    private static final String PASSWORD = "merchant-pass";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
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
    @DisplayName("冲红写出账的镜像凭证，批次进入 REVERSED，商户待结算回到原值")
    void reverseWritesMirroredEntry() {
        String payment = paidPayment(10_000);
        refund(payment, 4_000);
        String cookie = loginAdmin();
        String batchId = settledBatch(cookie);

        assertEquals(6_000L, ((Number) merchantBalanceRow(cookie).get("settledMinor")).longValue());

        ResponseEntity<Map> reversed = post(cookie, ENDPOINT + "/" + batchId + "/reverse", "{\"reason\":\"金额算错\"}");
        assertEquals(200, reversed.getStatusCode().value(), "已出账批次应能冲红: " + reversed.getBody());
        assertEquals("REVERSED", reversed.getBody().get("status"));
        assertEquals("JE-UNSETTLE-" + batchId, reversed.getBody().get("reversalEntryNo"));
        assertEquals("金额算错", reversed.getBody().get("reversalReason"));
        assertTrue(reversed.getBody().get("reversedAt") != null);
        assertEquals("JE-SETTLE-" + batchId, reversed.getBody().get("journalEntryNo"), "原结算凭证号保留：冲红不删历史，只是再加一张反向凭证");

        // 冲红也带批次号（ADR 0132）：出账与冲红同属一个批次，家族里两张凭证
        assertEquals(
                batchId,
                jdbc.sql("SELECT subject_no FROM journal_entry WHERE entry_no = :entryNo")
                        .param("entryNo", "JE-UNSETTLE-" + batchId)
                        .query(String.class)
                        .single(),
                "冲红凭证必须跟随出账写批次号");

        // 反向凭证：借 1101、贷 2201，金额仍是净额 6_000
        List<Map<String, Object>> lines = jdbc.sql(
                        """
                        SELECT account_code, direction, amount_minor
                        FROM journal_line WHERE entry_no = :entryNo ORDER BY id
                        """)
                .param("entryNo", "JE-UNSETTLE-" + batchId)
                .query((rs, rowNum) -> Map.<String, Object>of(
                        "account", rs.getString("account_code"),
                        "direction", rs.getString("direction"),
                        "amount", rs.getLong("amount_minor")))
                .list();
        assertEquals(2, lines.size());
        assertEquals("1101", lines.get(0).get("account"));
        assertEquals("DEBIT", lines.get(0).get("direction"));
        assertEquals(6_000L, lines.get(0).get("amount"));
        assertEquals("2201", lines.get(1).get("account"));
        assertEquals("CREDIT", lines.get(1).get("direction"));
        assertEquals(6_000L, lines.get(1).get("amount"));

        // 出账与冲红在 2201 上借贷相抵：已出账归零，待结算回到 10_000 - 4_000
        Map<String, Object> row = merchantBalanceRow(cookie);
        assertEquals(0L, ((Number) row.get("settledMinor")).longValue(), "冲红之后已出账必须相抵");
        assertEquals(6_000L, ((Number) row.get("payableMinor")).longValue(), "钱被收回，商户又欠着了");
    }

    @Test
    @DisplayName("冲红释放区间与凭证：同区间能重新生成批次，且新批次能再次出账")
    void reverseReleasesPeriodForRegeneration() {
        paidPayment(10_000);
        String cookie = loginAdmin();
        String batchId = settledBatch(cookie);
        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + batchId + "/reverse", "{\"reason\":\"区间选错\"}")
                        .getStatusCode()
                        .value());

        Integer released = jdbc.sql("SELECT count(*) FROM settlement_item WHERE batch_id = :id AND released_at IS NULL")
                .param("id", batchId)
                .query(Integer.class)
                .single();
        assertEquals(0, released, "冲红要释放明细，否则凭证永远被这份批次占着");

        ResponseEntity<Map> regenerated = generate(cookie, "MRC-DEFAULT", "CNY", FROM, TO);
        assertEquals(201, regenerated.getStatusCode().value(), "冲红之后同区间必须能重新生成: " + regenerated.getBody());
        String newBatchId = batchId(regenerated);
        assertTrue(!newBatchId.equals(batchId), "重新生成是一份新批次，不是复用原单据");

        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + newBatchId + "/confirm", "")
                        .getStatusCode()
                        .value());
        ResponseEntity<Map> settled = post(cookie, ENDPOINT + "/" + newBatchId + "/settle", "");
        assertEquals(200, settled.getStatusCode().value(), "新批次要能再次出账: " + settled.getBody());
        assertEquals("JE-SETTLE-" + newBatchId, settled.getBody().get("journalEntryNo"));
    }

    @Test
    @DisplayName("只有已出账批次能冲红：DRAFT / CONFIRMED 409，重复冲红 409")
    void rejectsReversalOutsideSettled() {
        paidPayment(10_000);
        String cookie = loginAdmin();
        String batchId = batchId(generate(cookie, "MRC-DEFAULT", "CNY", FROM, TO));

        assertEquals(
                409,
                post(cookie, ENDPOINT + "/" + batchId + "/reverse", "{\"reason\":\"冲红\"}")
                        .getStatusCode()
                        .value(),
                "没动过钱的批次改数走作废重生成，不需要反向凭证");

        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + batchId + "/confirm", "")
                        .getStatusCode()
                        .value());
        assertEquals(
                409,
                post(cookie, ENDPOINT + "/" + batchId + "/reverse", "{\"reason\":\"冲红\"}")
                        .getStatusCode()
                        .value());

        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + batchId + "/settle", "")
                        .getStatusCode()
                        .value());
        assertEquals(
                200,
                post(cookie, ENDPOINT + "/" + batchId + "/reverse", "{\"reason\":\"第一次\"}")
                        .getStatusCode()
                        .value());
        assertEquals(
                409,
                post(cookie, ENDPOINT + "/" + batchId + "/reverse", "{\"reason\":\"第二次\"}")
                        .getStatusCode()
                        .value(),
                "一张凭证只能被冲一次");

        Integer entries = jdbc.sql("SELECT count(*) FROM journal_entry WHERE entry_no = :entryNo")
                .param("entryNo", "JE-UNSETTLE-" + batchId)
                .query(Integer.class)
                .single();
        assertEquals(1, entries, "重复冲红不能记出第二张反向凭证");
    }

    @Test
    @DisplayName("净额为零的已出账批次也能冲红，但没有凭证可反向")
    void reversesZeroNetWithoutEntry() {
        String payment = paidPayment(10_000);
        refund(payment, 10_000);
        String cookie = loginAdmin();
        String batchId = settledBatch(cookie);

        ResponseEntity<Map> reversed = post(cookie, ENDPOINT + "/" + batchId + "/reverse", "{\"reason\":\"撤回\"}");
        assertEquals(200, reversed.getStatusCode().value(), "零额批次也要能撤回，否则区间永远占着");
        assertEquals("REVERSED", reversed.getBody().get("status"));
        assertNull(reversed.getBody().get("reversalEntryNo"), "零金额分录不合法，绝不能写凭证");

        Integer entries = jdbc.sql("SELECT count(*) FROM journal_entry WHERE entry_no = :entryNo")
                .param("entryNo", "JE-UNSETTLE-" + batchId)
                .query(Integer.class)
                .single();
        assertEquals(0, entries);
    }

    @Test
    @DisplayName("冲红只给平台管理员；商户用户 403，未登录 401")
    void restrictsReversalToPlatformAdmin() {
        paidPayment(10_000);
        String adminCookie = loginAdmin();
        String batchId = settledBatch(adminCookie);

        String merchantCookie = loginMerchant("MRC-DEFAULT", "reverse-user");
        assertEquals(
                403,
                post(merchantCookie, ENDPOINT + "/" + batchId + "/reverse", "{\"reason\":\"冲红\"}")
                        .getStatusCode()
                        .value(),
                "冲红把钱收回账上，与出账同权限");

        // 未登录也要先取 CSRF：否则 CSRF 过滤器先拦成 403，看不到 401 的真实语义
        ResponseEntity<String> csrf = rest.getForEntity("/api/console/auth/csrf", String.class);
        Map<String, String> cookies = new HashMap<>();
        collectCookies(csrf, cookies);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, cookieHeader(cookies));
        headers.add("X-XSRF-TOKEN", jsonField(csrf.getBody(), "token"));
        ResponseEntity<String> anonymous = rest.exchange(
                ENDPOINT + "/" + batchId + "/reverse",
                HttpMethod.POST,
                new HttpEntity<>("{\"reason\":\"冲红\"}", headers),
                String.class);
        assertEquals(401, anonymous.getStatusCode().value());
    }

    /** 生成 → 确认 → 出账，返回批次号。 */
    private String settledBatch(String cookie) {
        String batchId = batchId(generate(cookie, "MRC-DEFAULT", "CNY", FROM, TO));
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
        return batchId;
    }

    private Map<String, Object> merchantBalanceRow(String cookie) {
        ResponseEntity<Map> response = rest.exchange(
                "/api/console/billing/merchant-balances", HttpMethod.GET, new HttpEntity<>(headers(cookie)), Map.class);
        assertEquals(200, response.getStatusCode().value());
        List<Map<String, Object>> rows =
                (List<Map<String, Object>>) response.getBody().get("rows");
        return rows.stream()
                .filter(row -> "MRC-DEFAULT".equals(row.get("merchantId")) && "CNY".equals(row.get("currency")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("净额投影里没有默认商户，实际: " + rows));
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
        assertEquals(201, response.getStatusCode().value(), "生成批次应成功: " + response.getBody());
        return (String) ((Map<String, Object>) response.getBody().get("batch")).get("id");
    }

    private String paidPayment(long amountMinor) {
        String id = payments.createPayment(new PaymentApplicationService.CreatePaymentCommand(
                null, unique("M"), Money.ofMinor(amountMinor, CNY), "结算冲红测试", unique("IDEM")));
        payments.handleNotification("fake", "orderNo=" + id + "&status=SUCCEEDED", Map.of());
        return id;
    }

    private void refund(String paymentId, long amountMinor) {
        payments.refund(new PaymentApplicationService.RefundCommand(
                null, paymentId, Money.ofMinor(amountMinor, CNY), unique("RIDEM"), "结算冲红退款"));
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
